package com.privatednsguard.service

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.monitor.DnsMonitorNotificationHelper
import com.privatednsguard.receiver.WatchdogRestartReceiver
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

class PrivateDnsWatchdogService : Service() {

    private lateinit var repository: DnsGuardRepository
    private lateinit var notificationManager: NotificationManager
    private var dnsObserver: ContentObserver? = null
    private var instanceId: Int = 0

    // SupervisorJob ensures failures in child coroutines do not kill the root scope
    private val serviceJob = SupervisorJob()
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Watchdog coroutine error caught: ${throwable.message}", throwable)
    }
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob + exceptionHandler)

    private var debounceJob: Job? = null
    private var fastScreenOnJob: Job? = null
    private var monitorLoopJob: Job? = null
    private var snoozeTickerJob: Job? = null
    private var lastManualActionFastRetryElapsed: Long = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    // Screen is active: check immediately, enable 1s watcher, and arm active 1-min alarm
                    schedulePolicyCheck(debounceMs = 0L, triggerSource = "screen_unlock")
                    startFastScreenOnWatchdog()
                    startOneMinuteMonitorLoop()
                    if (::repository.isInitialized && repository.policyState.value.isGuardEnabled) {
                        WatchdogRestartReceiver.scheduleMonitorAlarm(this@PrivateDnsWatchdogService, screenInteractive = true)
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    // Screen turned off: stop 1s & 1m active loops and switch alarm to non-wakeup standby
                    // for zero overnight CPU wakeups and ultra-low battery consumption.
                    stopFastScreenOnWatchdog()
                    monitorLoopJob?.cancel()
                    monitorLoopJob = null
                    if (::repository.isInitialized && repository.policyState.value.isGuardEnabled) {
                        WatchdogRestartReceiver.scheduleMonitorAlarm(
                            this@PrivateDnsWatchdogService,
                            screenInteractive = false,
                            delayOverrideMs = WatchdogRestartReceiver.SCREEN_OFF_ARM_DELAY_MS
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "PrivateDnsWatchdog"

        const val FAST_SCREEN_ON_INTERVAL_MS = 1_000L // 1-second check while screen is ON
        const val MONITOR_INTERVAL_MS = 60_000L // 1-minute backup cadence + Doze alarm
        private const val MANUAL_ACTION_FAST_BACKOFF_MS = 15_000L

        const val ACTION_START = "com.privatednsguard.action.START"
        const val ACTION_STOP = "com.privatednsguard.action.STOP"
        const val ACTION_UPDATE = "com.privatednsguard.action.UPDATE"
        const val ACTION_CHECK_NOW = "com.privatednsguard.action.CHECK_NOW"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var explicitStopRequested: Boolean = false

        private val instanceCounter = AtomicInteger(0)

        @Volatile
        private var activeInstanceId: Int = 0

        /**
         * Starts the foreground monitor service and guarantees the 1-minute AlarmManager backup is scheduled.
         * Returns true if startForegroundService succeeded, or false if Android blocked background FGS start.
         */
        fun start(context: Context, reportIfBlocked: Boolean = true): Boolean {
            val appContext = context.applicationContext
            explicitStopRequested = false

            // Always ensure the 1-minute AlarmManager monitor is armed even if FGS is restricted
            WatchdogRestartReceiver.scheduleMonitorAlarm(appContext)

            return try {
                val intent = Intent(appContext, PrivateDnsWatchdogService::class.java).apply {
                    action = ACTION_START
                }
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (e: Throwable) {
                Log.w(TAG, "Failed startForegroundService (background limit): ${e.javaClass.simpleName}: ${e.message}")
                if (reportIfBlocked) {
                    try {
                        DnsGuardRepository.getInstance(appContext)
                            .reportBackgroundServiceBlocked(e.javaClass.simpleName)
                    } catch (_: Throwable) {
                    }
                }
                false
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            explicitStopRequested = true
            WatchdogRestartReceiver.cancelAllAlarms(appContext)
            try {
                // stopService never spawns the service if already dead and never throws background start errors
                appContext.stopService(Intent(appContext, PrivateDnsWatchdogService::class.java))
            } catch (e: Throwable) {
                Log.w(TAG, "Failed stopService: ${e.message}")
            }
        }

        fun update(context: Context) {
            val appContext = context.applicationContext
            val repository = DnsGuardRepository.getInstance(appContext)
            if (!repository.policyState.value.isGuardEnabled) {
                if (isRunning) stop(appContext)
                return
            }

            if (isRunning) {
                try {
                    val intent = Intent(appContext, PrivateDnsWatchdogService::class.java).apply {
                        action = ACTION_UPDATE
                    }
                    appContext.startService(intent)
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed updateService, refreshing notification directly: ${e.message}")
                    refreshStatusNotificationDirect(appContext)
                }
            } else {
                start(appContext, reportIfBlocked = false)
            }
        }

        fun refreshStatusNotificationDirect(context: Context) {
            if (!isRunning) return
            try {
                val appContext = context.applicationContext
                val repository = DnsGuardRepository.getInstance(appContext)
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notification = DnsMonitorNotificationHelper.buildStatusNotification(
                    context = appContext,
                    state = repository.policyState.value,
                    isSnoozed = repository.isSnoozed()
                )
                nm.notify(DnsMonitorNotificationHelper.NOTIFICATION_STATUS_ID, notification)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instanceId = instanceCounter.incrementAndGet()
        activeInstanceId = instanceId
        Log.i(TAG, "PrivateDnsWatchdogService onCreate (instance=$instanceId)")
        isRunning = true
        explicitStopRequested = false

        repository = DnsGuardRepository.getInstance(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        DnsMonitorNotificationHelper.ensureChannels(this)
        repository.refreshState()

        if (!ensureForegroundSafely()) {
            // OS blocked FGS promotion during a background/sticky restart; stop cleanly without crashing
            explicitStopRequested = true
            isRunning = false
            repository.setMonitorServiceRunning(false)
            WatchdogRestartReceiver.scheduleMonitorAlarm(this)
            stopSelf()
            return
        }

        repository.setMonitorServiceRunning(true)

        registerDnsObserver()
        registerScreenStateReceiver()
        if (isScreenInteractive()) {
            startOneMinuteMonitorLoop()
            startFastScreenOnWatchdog()
        }
        scheduleSnoozeWatcherIfNeeded()

        if (repository.policyState.value.isGuardEnabled) {
            WatchdogRestartReceiver.scheduleMonitorAlarm(this)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            explicitStopRequested = true
            WatchdogRestartReceiver.cancelAllAlarms(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // Always promote to foreground on every start command to avoid Android 12+ FGS timeout crashes
        if (!ensureForegroundSafely()) {
            explicitStopRequested = true
            isRunning = false
            repository.setMonitorServiceRunning(false)
            WatchdogRestartReceiver.scheduleMonitorAlarm(this)
            stopSelf()
            return START_NOT_STICKY
        }

        repository.refreshState()
        if (!repository.policyState.value.isGuardEnabled) {
            Log.i(TAG, "Guard is disabled; stopping watchdog service cleanly.")
            explicitStopRequested = true
            WatchdogRestartReceiver.cancelAllAlarms(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        WatchdogRestartReceiver.scheduleMonitorAlarm(this)
        scheduleSnoozeWatcherIfNeeded()
        if (isScreenInteractive()) {
            startOneMinuteMonitorLoop()
            startFastScreenOnWatchdog()
        }

        val trigger = when (intent?.action) {
            ACTION_UPDATE -> "policy_update"
            ACTION_CHECK_NOW -> "manual_check"
            null -> "system_sticky_restart"
            else -> "service_start"
        }

        updateStatusNotification()
        schedulePolicyCheck(debounceMs = 0L, triggerSource = trigger)

        return START_STICKY
    }

    private fun ensureForegroundSafely(): Boolean {
        return try {
            val notification = DnsMonitorNotificationHelper.buildStatusNotification(
                context = this,
                state = repository.policyState.value,
                isSnoozed = repository.isSnoozed()
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    DnsMonitorNotificationHelper.NOTIFICATION_STATUS_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(DnsMonitorNotificationHelper.NOTIFICATION_STATUS_ID, notification)
            }
            true
        } catch (e: Throwable) {
            Log.e(TAG, "startForeground failed cleanly: ${e.javaClass.simpleName}: ${e.message}")
            try {
                repository.reportBackgroundServiceBlocked(e.javaClass.simpleName)
            } catch (_: Throwable) {
            }
            false
        }
    }

    private fun updateStatusNotification() {
        try {
            val notification = DnsMonitorNotificationHelper.buildStatusNotification(
                context = this,
                state = repository.policyState.value,
                isSnoozed = repository.isSnoozed()
            )
            notificationManager.notify(DnsMonitorNotificationHelper.NOTIFICATION_STATUS_ID, notification)
        } catch (_: Throwable) {
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        repository.refreshState()
        if (repository.policyState.value.isGuardEnabled && !explicitStopRequested) {
            Log.i(TAG, "App swiped from Recents. Keeping 1-minute alarm armed and scheduling watchdog recovery.")
            WatchdogRestartReceiver.scheduleMonitorAlarm(this)
            WatchdogRestartReceiver.scheduleImmediateRestart(this, delayMs = 2000L)
        }
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
    }

    private fun registerScreenStateReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            // ACTION_SCREEN_ON / ACTION_SCREEN_OFF / ACTION_USER_PRESENT are protected system broadcasts;
            // using RECEIVER_EXPORTED avoids OEM ROMs filtering system broadcasts on Android 14+.
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
        } catch (e: Throwable) {
            Log.w(TAG, "Could not register screenReceiver: ${e.message}")
        }
    }

    private fun registerDnsObserver() {
        if (dnsObserver != null) return

        val handler = Handler(Looper.getMainLooper())
        dnsObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val uriStr = uri?.toString()
                if (uriStr == null || uriStr.contains("private_dns", ignoreCase = true)) {
                    // Debounce rapid back-to-back Settings.Global writes (specifier + mode)
                    schedulePolicyCheck(debounceMs = 100L, triggerSource = "settings_observer")
                }
            }
        }

        val modeUri = Settings.Global.getUriFor(DnsGuardRepository.SETTINGS_PRIVATE_DNS_MODE)
        val specifierUri = Settings.Global.getUriFor(DnsGuardRepository.SETTINGS_PRIVATE_DNS_SPECIFIER)

        try {
            contentResolver.registerContentObserver(Settings.Global.CONTENT_URI, true, dnsObserver!!)
            contentResolver.registerContentObserver(modeUri, false, dnsObserver!!)
            contentResolver.registerContentObserver(specifierUri, false, dnsObserver!!)
            Log.d(TAG, "DnsObserver registered on Settings.Global Private DNS URIs")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to register content observer: ${e.message}", e)
        }
    }

    /**
     * Ultra-lightweight 1-second check that runs ONLY while the screen is ON.
     * Because Android's Settings.Global uses a shared-memory cache, compliant ticks perform
     * zero disk I/O, zero Room queries, and zero notification updates. Automatically stops on
     * ACTION_SCREEN_OFF so deep sleep & battery life are unaffected and OEM power managers
     * (like Honor MagicOS PowerGenie) do not kill the service.
     */
    private fun startFastScreenOnWatchdog() {
        if (fastScreenOnJob?.isActive == true) return
        fastScreenOnJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(FAST_SCREEN_ON_INTERVAL_MS)
                if (!isScreenInteractive()) {
                    break
                }
                try {
                    if (repository.hasLiveDnsDrift()) {
                        val state = repository.policyState.value
                        val nowElapsed = SystemClock.elapsedRealtime()
                        if (state.manualActionRequired &&
                            (nowElapsed - lastManualActionFastRetryElapsed) < MANUAL_ACTION_FAST_BACKOFF_MS
                        ) {
                            continue
                        }
                        lastManualActionFastRetryElapsed = nowElapsed
                        performCheck("fast_1s_monitor")
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Fast screen-on watchdog error: ${e.message}", e)
                }
            }
        }
    }

    private fun stopFastScreenOnWatchdog() {
        fastScreenOnJob?.cancel()
        fastScreenOnJob = null
    }

    private fun schedulePolicyCheck(debounceMs: Long = 250L, triggerSource: String = "monitor") {
        debounceJob?.cancel()
        debounceJob = serviceScope.launch {
            if (debounceMs > 0) {
                delay(debounceMs)
            }
            performCheck(triggerSource)
        }
    }

    /**
     * Runs every 1 minute while the screen is ON (automatically paused on ACTION_SCREEN_OFF).
     * Paired with the screen-aware AlarmManager monitor in WatchdogRestartReceiver.
     */
    private fun startOneMinuteMonitorLoop() {
        if (monitorLoopJob?.isActive == true) return
        monitorLoopJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(MONITOR_INTERVAL_MS)
                if (!isScreenInteractive()) {
                    break
                }
                try {
                    performCheck("service_1min")
                } catch (e: Throwable) {
                    Log.e(TAG, "1-minute monitor loop error: ${e.message}", e)
                }
            }
        }
    }

    private suspend fun performCheck(triggerSource: String) {
        repository.runMonitorCheck(triggerSource = triggerSource, notifyUser = true)
        updateStatusNotification()

        // Keep the active 1-minute AlarmManager backup armed while screen is ON
        if (repository.policyState.value.isGuardEnabled && isScreenInteractive()) {
            WatchdogRestartReceiver.scheduleMonitorAlarm(this, screenInteractive = true)
        }
    }

    /**
     * Only runs while a snooze is actively counting down (zero CPU wakeups when not snoozed),
     * preventing OEM power managers like Honor MagicOS PowerGenie from killing the service
     * for excessive background wakeups.
     */
    private fun scheduleSnoozeWatcherIfNeeded() {
        snoozeTickerJob?.cancel()
        val initialRemaining = repository.getRemainingSnoozeSeconds()
        if (initialRemaining <= 0L) return

        snoozeTickerJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                val remainingSec = repository.getRemainingSnoozeSeconds()
                if (remainingSec <= 0L) {
                    // Snooze just expired — immediately enforce policy and exit loop!
                    repository.refreshState()
                    performCheck("snooze_expired")
                    break
                }
                repository.refreshState()
                updateStatusNotification()
                val sleepMs = minOf(30_000L, remainingSec * 1000L + 250L)
                delay(sleepMs)
            }
        }
    }

    override fun onDestroy() {
        val isLatestInstance = (instanceId == activeInstanceId)
        Log.i(TAG, "PrivateDnsWatchdogService onDestroy (instance=$instanceId, latest=$isLatestInstance, explicitStop=$explicitStopRequested)")

        if (isLatestInstance) {
            isRunning = false
        }

        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }

        dnsObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (_: Throwable) {
            }
            dnsObserver = null
        }

        serviceJob.cancel()

        if (isLatestInstance && ::repository.isInitialized) {
            repository.setMonitorServiceRunning(false)
            if (!explicitStopRequested && repository.policyState.value.isGuardEnabled) {
                Log.w(TAG, "Watchdog service terminated unexpectedly while guard is enabled! Alerting user and scheduling recovery.")
                DnsMonitorNotificationHelper.showGuardDownNotification(
                    context = this,
                    reason = "Monitor service was stopped by the system",
                    forceNotify = true
                )
                WatchdogRestartReceiver.scheduleMonitorAlarm(this)
                WatchdogRestartReceiver.scheduleImmediateRestart(this, delayMs = 3000L)
            }
        }

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

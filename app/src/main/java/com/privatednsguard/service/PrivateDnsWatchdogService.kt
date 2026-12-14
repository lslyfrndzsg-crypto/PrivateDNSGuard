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
    private var monitorLoopJob: Job? = null
    private var snoozeTickerJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    // Check immediately when screen turns on or device unlocks
                    schedulePolicyCheck(debounceMs = 0L, triggerSource = "screen_unlock")
                }
            }
        }
    }

    companion object {
        private const val TAG = "PrivateDnsWatchdog"

        const val MONITOR_INTERVAL_MS = 60_000L // 1-minute monitor cadence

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
        startOneMinuteMonitorLoop()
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

    private fun registerScreenStateReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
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
                // Debounce rapid back-to-back Settings.Global writes (specifier + mode)
                schedulePolicyCheck(debounceMs = 250L, triggerSource = "settings_observer")
            }
        }

        val modeUri = Settings.Global.getUriFor(DnsGuardRepository.SETTINGS_PRIVATE_DNS_MODE)
        val specifierUri = Settings.Global.getUriFor(DnsGuardRepository.SETTINGS_PRIVATE_DNS_SPECIFIER)

        try {
            contentResolver.registerContentObserver(modeUri, true, dnsObserver!!)
            contentResolver.registerContentObserver(specifierUri, true, dnsObserver!!)
            Log.d(TAG, "DnsObserver registered on Settings.Global Private DNS URIs")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to register content observer: ${e.message}", e)
        }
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
     * Runs every 1 minute while the service is awake.
     * Paired with the Doze-resistant 1-minute AlarmManager monitor in WatchdogRestartReceiver
     * so checking never stalls even when CPU sleeps.
     */
    private fun startOneMinuteMonitorLoop() {
        monitorLoopJob?.cancel()
        monitorLoopJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(MONITOR_INTERVAL_MS)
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
        repository.checkAppBlockerServiceHealth()
        updateStatusNotification()

        // Keep the 1-minute AlarmManager backup continuously armed while guard is enabled
        if (repository.policyState.value.isGuardEnabled) {
            WatchdogRestartReceiver.scheduleMonitorAlarm(this)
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

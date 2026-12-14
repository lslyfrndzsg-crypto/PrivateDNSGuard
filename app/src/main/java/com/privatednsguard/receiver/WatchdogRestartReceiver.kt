package com.privatednsguard.receiver

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.service.PrivateDnsWatchdogService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 1-minute Doze-resistant AlarmManager monitor and self-healing receiver.
 *
 * Every 1 minute while Guard is enabled:
 * 1. Reschedules the next 1-minute alarm immediately so the chain never breaks.
 * 2. Runs the unified DnsMonitorEngine check -> auto-fix -> read-back verification -> alert pipeline
 *    directly under a brief WakeLock (works even if Android blocks restarting the foreground service).
 * 3. Ensures PrivateDnsWatchdogService is alive; if Android 12+ blocks restarting it from background,
 *    notifies the user that manual action is required rather than entering an infinite retry storm.
 */
class WatchdogRestartReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Log.d(TAG, "WatchdogRestartReceiver triggered with action: $action")

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            Log.d(TAG, "Device still locked (Direct Boot). Deferring monitor until user unlock.")
            return
        }

        val appContext = context.applicationContext
        val pendingResult = goAsync()

        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "PrivateDNSGuard:MonitorWakeLock"
        )?.apply {
            setReferenceCounted(false)
            acquire(10_000L) // Bounded 10-second safety timeout
        }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repository = DnsGuardRepository.getInstance(appContext)
                repository.refreshState()
                val state = repository.policyState.value

                if (!state.isGuardEnabled) {
                    cancelAllAlarms(appContext)
                    return@launch
                }

                val isScreenOn = powerManager?.isInteractive ?: true

                if (!isScreenOn && action == ACTION_HEARTBEAT_ALARM) {
                    // Screen is OFF (alarm piggybacked on another system wakeup).
                    // Only run full enforcement if DNS actually drifted; otherwise do zero heavy work
                    // and keep a non-wakeup alarm armed so it triggers immediately when screen wakes.
                    if (repository.hasLiveDnsDrift()) {
                        repository.runMonitorCheck(triggerSource = "alarm_idle_drift", notifyUser = true)
                    }
                    scheduleMonitorAlarm(appContext, screenInteractive = false)
                    return@launch
                }

                // Screen is ON (or explicit recovery alarm): keep active 1-minute cadence armed
                scheduleMonitorAlarm(appContext, screenInteractive = isScreenOn)

                // Run full check -> auto-fix -> verify -> log -> manual-action alert directly
                val source = if (action == ACTION_RESTART_WATCHDOG) "alarm_recovery" else "alarm_1min"
                repository.runMonitorCheck(triggerSource = source, notifyUser = true)

                // Keep foreground monitor service alive (if killed by OS/OEM, try to resurrect once per cycle)
                if (!PrivateDnsWatchdogService.isRunning) {
                    PrivateDnsWatchdogService.start(appContext, reportIfBlocked = true)
                } else {
                    PrivateDnsWatchdogService.refreshStatusNotificationDirect(appContext)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error during 1-minute alarm monitor cycle: ${e.message}", e)
            } finally {
                wakeLock?.let {
                    if (it.isHeld) {
                        try {
                            it.release()
                        } catch (_: Throwable) {
                        }
                    }
                }
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "WatchdogRestartReceiver"
        const val ACTION_RESTART_WATCHDOG = "com.privatednsguard.action.RESTART_WATCHDOG"
        const val ACTION_HEARTBEAT_ALARM = "com.privatednsguard.action.HEARTBEAT_ALARM"

        private const val REQUEST_CODE_RESTART = 1001
        private const val REQUEST_CODE_HEARTBEAT = 1002
        const val MONITOR_INTERVAL_MS = 60 * 1000L // 1 minute active cadence while screen is ON
        const val SCREEN_OFF_ARM_DELAY_MS = 10 * 1000L // Non-wakeup arm delay so screen-on triggers immediately

        fun scheduleImmediateRestart(context: Context, delayMs: Long = 2000L) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, WatchdogRestartReceiver::class.java).apply {
                action = ACTION_RESTART_WATCHDOG
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                REQUEST_CODE_RESTART,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            scheduleAlarm(appContext, delayMs, pendingIntent, wakeup = true)
        }

        /**
         * Schedules the 1-minute monitor alarm:
         * - When screen is ON (`screenInteractive == true`): active 1-minute wakeup alarm so DNS is enforced
         *   even if the OEM froze/killed PrivateDnsWatchdogService.
         * - When screen is OFF (`screenInteractive == false`): non-wakeup ELAPSED_REALTIME alarm that
         *   NEVER wakes the sleeping CPU (0 standby wakeups / ~0% overnight battery), yet fires immediately
         *   the moment the device wakes up to resume active monitoring.
         */
        fun scheduleMonitorAlarm(
            context: Context,
            screenInteractive: Boolean? = null,
            delayOverrideMs: Long? = null
        ) {
            val appContext = context.applicationContext
            val isInteractive = screenInteractive ?: try {
                val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isInteractive ?: true
            } catch (_: Throwable) {
                true
            }

            val intent = Intent(appContext, WatchdogRestartReceiver::class.java).apply {
                action = ACTION_HEARTBEAT_ALARM
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                REQUEST_CODE_HEARTBEAT,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val delayMs = delayOverrideMs ?: MONITOR_INTERVAL_MS
            scheduleAlarm(appContext, delayMs, pendingIntent, wakeup = isInteractive)
        }

        /** Backwards-compatible alias for scheduleMonitorAlarm. */
        fun schedulePeriodicAlarm(context: Context) = scheduleMonitorAlarm(context)

        private fun scheduleAlarm(
            context: Context,
            delayMs: Long,
            pendingIntent: PendingIntent,
            wakeup: Boolean
        ) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            val alarmType = if (wakeup) AlarmManager.ELAPSED_REALTIME_WAKEUP else AlarmManager.ELAPSED_REALTIME

            try {
                if (!wakeup) {
                    // Non-wakeup alarm: never breaks CPU deep sleep while screen is off
                    alarmManager.set(alarmType, triggerAt, pendingIntent)
                    return
                }

                val canUseExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
                if (canUseExact) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        alarmManager.setExactAndAllowWhileIdle(alarmType, triggerAt, pendingIntent)
                    } else {
                        alarmManager.setExact(alarmType, triggerAt, pendingIntent)
                    }
                } else {
                    alarmManager.setAndAllowWhileIdle(alarmType, triggerAt, pendingIntent)
                }
            } catch (se: SecurityException) {
                // Graceful fallback if exact alarm permission was revoked concurrently
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && wakeup) {
                        alarmManager.setAndAllowWhileIdle(alarmType, triggerAt, pendingIntent)
                    } else {
                        alarmManager.set(alarmType, triggerAt, pendingIntent)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed fallback alarm schedule: ${e.message}")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to schedule monitor alarm: ${e.message}")
            }
        }

        fun cancelPeriodicAlarm(context: Context) = cancelAllAlarms(context)

        fun cancelAllAlarms(context: Context) {
            val appContext = context.applicationContext
            val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

            cancelAlarmByAction(appContext, alarmManager, ACTION_HEARTBEAT_ALARM, REQUEST_CODE_HEARTBEAT)
            cancelAlarmByAction(appContext, alarmManager, ACTION_RESTART_WATCHDOG, REQUEST_CODE_RESTART)
        }

        private fun cancelAlarmByAction(
            context: Context,
            alarmManager: AlarmManager,
            action: String,
            requestCode: Int
        ) {
            val intent = Intent(context, WatchdogRestartReceiver::class.java).apply {
                this.action = action
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pendingIntent != null) {
                alarmManager.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        }
    }
}

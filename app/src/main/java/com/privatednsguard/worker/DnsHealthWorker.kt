package com.privatednsguard.worker

import android.content.Context
import android.os.PowerManager
import android.os.UserManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.receiver.WatchdogRestartReceiver
import com.privatednsguard.service.PrivateDnsWatchdogService
import java.util.concurrent.TimeUnit

class DnsHealthWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val userManager = applicationContext.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            return Result.retry()
        }

        val repository = DnsGuardRepository.getInstance(applicationContext)
        repository.refreshState()

        val state = repository.policyState.value
        if (state.isGuardEnabled) {
            val powerManager = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val isScreenOn = powerManager?.isInteractive ?: true

            if (isScreenOn) {
                // Screen is ON: re-arm active 1-min alarm, run full check, and ensure service is alive
                WatchdogRestartReceiver.scheduleMonitorAlarm(applicationContext, screenInteractive = true)
                repository.runMonitorCheck(triggerSource = "workmanager_health", notifyUser = true)
                if (!PrivateDnsWatchdogService.isRunning) {
                    PrivateDnsWatchdogService.start(applicationContext, reportIfBlocked = true)
                }
            } else {
                // Screen is OFF: keep non-wakeup standby alarm armed (triggers instantly on screen-on),
                // only fix if DNS drifted, and avoid overnight background FGS start alerts while asleep
                WatchdogRestartReceiver.scheduleMonitorAlarm(
                    applicationContext,
                    screenInteractive = false,
                    delayOverrideMs = WatchdogRestartReceiver.SCREEN_OFF_ARM_DELAY_MS
                )
                if (repository.hasLiveDnsDrift()) {
                    repository.runMonitorCheck(triggerSource = "workmanager_idle_drift", notifyUser = true)
                }
            }
        }

        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "dns_health_checker_work"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder().build()
            val request = PeriodicWorkRequestBuilder<DnsHealthWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

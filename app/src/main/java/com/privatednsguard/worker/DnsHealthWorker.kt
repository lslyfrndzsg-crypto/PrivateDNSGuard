package com.privatednsguard.worker

import android.content.Context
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
        // Always check App Blocker service health even if DNS Guard is off
        repository.checkAppBlockerServiceHealth()

        if (state.isGuardEnabled) {
            // Re-arm the 1-minute AlarmManager monitor in case OEM cleared alarms
            WatchdogRestartReceiver.scheduleMonitorAlarm(applicationContext)

            // Run full check -> auto-fix -> verify -> manual-action reporting
            repository.runMonitorCheck(triggerSource = "workmanager_health", notifyUser = true)

            // Resurrect foreground service if it was terminated
            if (!PrivateDnsWatchdogService.isRunning) {
                PrivateDnsWatchdogService.start(applicationContext, reportIfBlocked = true)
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

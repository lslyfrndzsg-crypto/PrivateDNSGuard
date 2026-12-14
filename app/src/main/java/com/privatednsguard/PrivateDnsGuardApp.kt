package com.privatednsguard

import android.app.Application
import android.content.Context
import android.os.UserManager
import com.privatednsguard.data.repository.AppBlockerRepository
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.monitor.DnsMonitorNotificationHelper
import com.privatednsguard.receiver.WatchdogRestartReceiver
import com.privatednsguard.shizuku.ShizukuManager
import com.privatednsguard.worker.DnsHealthWorker

class PrivateDnsGuardApp : Application() {

    override fun onCreate() {
        super.onCreate()

        DnsMonitorNotificationHelper.ensureChannels(this)

        val userManager = getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            // Avoid accessing credential-encrypted SharedPreferences / Room DB during Direct Boot
            return
        }

        val repository = DnsGuardRepository.getInstance(this)
        repository.refreshState()

        // Initialize Shizuku binder listeners
        ShizukuManager.init {
            repository.refreshState()
            AppBlockerRepository.getInstance(this).refreshState()
        }

        // Schedule periodic backup health worker
        DnsHealthWorker.schedule(this)

        // Ensure the 1-minute AlarmManager monitor is armed if guard is enabled.
        // Do NOT call startForegroundService blindly here because Application.onCreate()
        // also executes for background triggers (WorkManager, ShizukuProvider) where Android 12+
        // blocks FGS starts. MainActivity, BootReceiver, and WatchdogRestartReceiver handle service startup.
        if (repository.policyState.value.isGuardEnabled) {
            WatchdogRestartReceiver.scheduleMonitorAlarm(this)
        }
    }
}

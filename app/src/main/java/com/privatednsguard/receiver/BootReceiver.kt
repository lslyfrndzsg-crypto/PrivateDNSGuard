package com.privatednsguard.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.service.PrivateDnsWatchdogService
import com.privatednsguard.worker.DnsHealthWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            Log.d(TAG, "Ignoring $action while device is locked; will start on USER_UNLOCKED/BOOT_COMPLETED.")
            return
        }

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> {
                val appContext = context.applicationContext
                val repository = DnsGuardRepository.getInstance(appContext)
                repository.refreshState()

                DnsHealthWorker.schedule(appContext)

                if (repository.policyState.value.isGuardEnabled) {
                    Log.i(TAG, "Resuming 1-minute DNS monitor after $action")
                    WatchdogRestartReceiver.scheduleMonitorAlarm(appContext)
                    // USER_UNLOCKED can fire just before BOOT_COMPLETED without FGS start exemption;
                    // defer reporting a block until BOOT_COMPLETED or the 1-minute alarm runs.
                    val reportIfBlocked = action != Intent.ACTION_USER_UNLOCKED
                    val started = PrivateDnsWatchdogService.start(appContext, reportIfBlocked = reportIfBlocked)

                    // If OS blocked starting the FGS on boot, still verify/fix DNS & App Blocker right away
                    if (!started) {
                        val pendingResult = goAsync()
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                repository.runMonitorCheck(triggerSource = "boot_fallback", notifyUser = true)
                                repository.checkAppBlockerServiceHealth()
                            } finally {
                                pendingResult.finish()
                            }
                        }
                    }
                } else {
                    repository.checkAppBlockerServiceHealth()
                }
            }
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}

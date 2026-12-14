package com.privatednsguard

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.monitor.DnsMonitorNotificationHelper
import com.privatednsguard.receiver.WatchdogRestartReceiver
import com.privatednsguard.service.PrivateDnsWatchdogService

/**
 * Lightweight, invisible trampoline activity invoked directly from the "Restart Guard"
 * notification action (or notification tap) when the guard service goes down.
 *
 * Because this runs as a foreground Activity launched by a direct user tap, Android 12-15
 * always permits starting PrivateDnsWatchdogService without ForegroundServiceStartNotAllowedException.
 * It never disables protection or exposes settings, so it is safe to run even when Master PIN is enabled.
 */
class RestartGuardActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appContext = applicationContext
        val repository = DnsGuardRepository.getInstance(appContext)
        repository.refreshState()

        if (!repository.policyState.value.isGuardEnabled) {
            repository.setGuardEnabled(true)
        }

        WatchdogRestartReceiver.scheduleMonitorAlarm(appContext)
        val started = PrivateDnsWatchdogService.start(appContext, reportIfBlocked = false)

        if (started) {
            DnsMonitorNotificationHelper.cancelGuardDownNotification(appContext)
            Toast.makeText(appContext, "PrivateDNS Guard restarted & monitoring", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(appContext, "Could not restart Guard — open app to check settings", Toast.LENGTH_LONG).show()
        }

        finish()
        disableTransitionAnimation()
    }

    @Suppress("DEPRECATION")
    private fun disableTransitionAnimation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }
}

package com.privatednsguard.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.privatednsguard.AppBlockedActivity
import com.privatednsguard.blocker.AppBlockerDecision
import com.privatednsguard.blocker.AppBlockerEngine
import com.privatednsguard.data.repository.AppBlockerRepository
import com.privatednsguard.monitor.DnsMonitorNotificationHelper

/**
 * Real-time AccessibilityService that intercepts launches of user-selected blocked apps
 * (including prominent social media apps). Persists automatically across device reboots
 * once enabled in Android Accessibility Settings.
 */
class AppBlockerAccessibilityService : AccessibilityService() {

    private lateinit var repository: AppBlockerRepository
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastBlockedPackage: String? = null
    private var lastBlockedElapsedMs: Long = 0L

    companion object {
        private const val TAG = "AppBlockerService"
        private const val BLOCK_DEBOUNCE_MS = 700L

        @Volatile
        var isConnected: Boolean = false
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "AppBlockerAccessibilityService connected")
        isConnected = true
        repository = AppBlockerRepository.getInstance(this)
        repository.refreshState()
        DnsMonitorNotificationHelper.cancelAppBlockerDownNotification(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }

        val foregroundPkg = event.packageName?.toString() ?: return
        if (!::repository.isInitialized) {
            repository = AppBlockerRepository.getInstance(this)
        }

        val state = repository.blockerState.value
        val decision = AppBlockerEngine.evaluate(
            foregroundPackage = foregroundPkg,
            ownPackageName = packageName,
            isBlockerEnabled = state.isBlockerEnabled,
            blockedPackages = state.blockedPackages
        )

        if (decision is AppBlockerDecision.Block) {
            val now = SystemClock.elapsedRealtime()
            if (decision.packageName == lastBlockedPackage && (now - lastBlockedElapsedMs) < BLOCK_DEBOUNCE_MS) {
                return
            }
            lastBlockedPackage = decision.packageName
            lastBlockedElapsedMs = now

            val appName = repository.resolveAppName(decision.packageName)
            Log.i(TAG, "Blocking app launch: $appName (${decision.packageName})")
            repository.recordBlockedAttempt(appName)

            // Immediately return to Home (guaranteed to work across all OEMs including MIUI/ColorOS)
            performGlobalAction(GLOBAL_ACTION_HOME)

            // Present clear full-screen "App Blocked" screen cleanly after Home transition
            val blockIntent = Intent(this, AppBlockedActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(AppBlockedActivity.EXTRA_BLOCKED_PACKAGE, decision.packageName)
                putExtra(AppBlockedActivity.EXTRA_BLOCKED_APP_NAME, appName)
            }

            mainHandler.postDelayed({
                try {
                    startActivity(blockIntent)
                } catch (e: Throwable) {
                    Log.w(TAG, "Could not show AppBlockedActivity overlay: ${e.message}")
                }
            }, 150L)
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "AppBlockerAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        notifyIfBlockerStillActive()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        mainHandler.removeCallbacksAndMessages(null)
        notifyIfBlockerStillActive()
        super.onDestroy()
    }

    private fun notifyIfBlockerStillActive() {
        if (::repository.isInitialized) {
            repository.refreshState()
            val state = repository.blockerState.value
            if (state.isBlockerEnabled && state.blockedPackages.isNotEmpty()) {
                DnsMonitorNotificationHelper.showAppBlockerDownNotification(
                    context = this,
                    blockedAppCount = state.blockedPackages.size,
                    forceNotify = true
                )
            }
        }
    }
}

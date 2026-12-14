package com.privatednsguard.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.privatednsguard.MainActivity
import com.privatednsguard.R
import com.privatednsguard.RestartGuardActivity
import com.privatednsguard.data.model.DnsMode
import com.privatednsguard.data.model.DnsPolicyState
import com.privatednsguard.data.security.SecurityManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DnsMonitorNotificationHelper {

    const val CHANNEL_STATUS_ID = "dns_guard_watchdog_status"
    const val CHANNEL_ALERT_ID = "dns_guard_tamper_alert"
    const val CHANNEL_MANUAL_ACTION_ID = "dns_guard_manual_action"
    const val CHANNEL_GUARD_DOWN_ID = "dns_guard_service_down"
    const val CHANNEL_APP_BLOCKER_DOWN_ID = "app_blocker_service_down"

    const val NOTIFICATION_STATUS_ID = 2001
    const val NOTIFICATION_ALERT_ID = 2002
    const val NOTIFICATION_MANUAL_ACTION_ID = 2003
    const val NOTIFICATION_GUARD_DOWN_ID = 2004
    const val NOTIFICATION_APP_BLOCKER_DOWN_ID = 2005

    private const val PREFS_ALERT_DEDUP = "dns_monitor_alert_dedup"
    private const val KEY_LAST_MANUAL_KEY = "last_manual_key"
    private const val KEY_LAST_MANUAL_AT = "last_manual_at"
    private const val KEY_LAST_GUARD_DOWN_AT = "last_guard_down_at"
    private const val KEY_LAST_APP_BLOCKER_DOWN_AT = "last_app_blocker_down_at"
    private const val MANUAL_ALERT_COOLDOWN_MS = 15 * 60 * 1000L // Re-remind every 15 min if unresolved

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val statusChannel = NotificationChannel(
                CHANNEL_STATUS_ID,
                "Watchdog Monitor Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows the ongoing 1-minute monitoring status of PrivateDNS Guard"
                setShowBadge(false)
            }

            val alertChannel = NotificationChannel(
                CHANNEL_ALERT_ID,
                "Tamper Auto-Fix Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority alerts when an unauthorized Private DNS change is detected and fixed"
                enableVibration(true)
                setShowBadge(true)
            }

            val manualActionChannel = NotificationChannel(
                CHANNEL_MANUAL_ACTION_ID,
                "Manual Action Required",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Urgent alerts when PrivateDNS Guard cannot auto-fix DNS or requires manual intervention"
                enableVibration(true)
                setShowBadge(true)
            }

            val guardDownChannel = NotificationChannel(
                CHANNEL_GUARD_DOWN_ID,
                "Guard Down Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Immediate alerts when the PrivateDNS Guard monitor goes down, with 1-click restart"
                enableVibration(true)
                setShowBadge(true)
            }

            val appBlockerDownChannel = NotificationChannel(
                CHANNEL_APP_BLOCKER_DOWN_ID,
                "App Blocker Service Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Immediate alerts if Android or OEM kills the App Blocker Accessibility Service"
                enableVibration(true)
                setShowBadge(true)
            }

            nm.createNotificationChannel(statusChannel)
            nm.createNotificationChannel(alertChannel)
            nm.createNotificationChannel(manualActionChannel)
            nm.createNotificationChannel(guardDownChannel)
            nm.createNotificationChannel(appBlockerDownChannel)
        }
    }

    fun buildStatusNotification(
        context: Context,
        state: DnsPolicyState,
        isSnoozed: Boolean
    ): Notification {
        ensureChannels(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lastCheckSuffix = if (state.lastMonitorCheckAt > 0L) {
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            " • Checked ${fmt.format(Date(state.lastMonitorCheckAt))}"
        } else {
            ""
        }

        val title: String
        val content: String

        when {
            state.manualActionRequired -> {
                title = "PrivateDNS Guard: Manual Action Needed"
                content = (state.manualActionTitle ?: "Tap to resolve monitoring issue") + lastCheckSuffix
            }
            isSnoozed -> {
                val mins = (state.snoozeRemainingSeconds / 60) + 1
                title = "PrivateDNS Guard: Paused ($mins min left)"
                content = "Protection is temporarily snoozed. Tap to resume."
            }
            state.isGuardEnabled -> {
                title = "PrivateDNS Guard: Monitoring (1-min)"
                val targetDisplay = if (state.targetMode == DnsMode.HOSTNAME) {
                    state.targetSpecifier
                } else {
                    state.targetMode.displayName
                }
                content = "Locked: $targetDisplay$lastCheckSuffix"
            }
            else -> {
                title = "PrivateDNS Guard: Disarmed"
                content = "DNS protection is turned off."
            }
        }

        return NotificationCompat.Builder(context, CHANNEL_STATUS_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    fun showTamperAutoFixedNotification(
        context: Context,
        attempted: String,
        restored: String
    ) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundEnabled = try {
            SecurityManager(context).isAlertSoundEnabled()
        } catch (_: Throwable) {
            true
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ALERT_ID)
            .setContentTitle("DNS Tamper Detected & Fixed")
            .setContentText("Changed to $attempted -> Restored $restored")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "An unauthorized change to Private DNS was detected.\n" +
                            "Detected: $attempted\n" +
                            "PrivateDNS Guard automatically restored your target DNS ($restored)."
                )
            )
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingOpen)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)

        if (soundEnabled) {
            builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
        }

        try {
            nm.notify(NOTIFICATION_ALERT_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    fun showManualActionRequiredNotification(
        context: Context,
        actionType: ManualActionType,
        title: String,
        message: String,
        forceNotify: Boolean = false
    ) {
        ensureChannels(context)

        val dedupPrefs = context.getSharedPreferences(PREFS_ALERT_DEDUP, Context.MODE_PRIVATE)
        val issueKey = "${actionType.name}:$title"
        val lastKey = dedupPrefs.getString(KEY_LAST_MANUAL_KEY, null)
        val lastAt = dedupPrefs.getLong(KEY_LAST_MANUAL_AT, 0L)
        val now = System.currentTimeMillis()

        if (!forceNotify && issueKey == lastKey && (now - lastAt) < MANUAL_ALERT_COOLDOWN_MS) {
            return
        }

        dedupPrefs.edit()
            .putString(KEY_LAST_MANUAL_KEY, issueKey)
            .putLong(KEY_LAST_MANUAL_AT, now)
            .apply()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpenApp = PendingIntent.getActivity(
            context,
            2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundEnabled = try {
            SecurityManager(context).isAlertSoundEnabled()
        } catch (_: Throwable) {
            true
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_MANUAL_ACTION_ID)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingOpenApp)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .addAction(
                R.drawable.ic_launcher_foreground,
                "Open Guard",
                pendingOpenApp
            )

        // Add direct Android Settings action when the user needs to manually inspect/fix DNS
        if (actionType == ManualActionType.FIX_SYSTEM_DNS) {
            val dnsSettingsIntent = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val pendingDnsSettings = PendingIntent.getActivity(
                context,
                3,
                dnsSettingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                R.drawable.ic_launcher_foreground,
                "Network Settings",
                pendingDnsSettings
            )
        }

        if (soundEnabled) {
            builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
        }

        try {
            nm.notify(NOTIFICATION_MANUAL_ACTION_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    fun cancelManualActionNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_MANUAL_ACTION_ID)
            context.getSharedPreferences(PREFS_ALERT_DEDUP, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_MANUAL_KEY)
                .remove(KEY_LAST_MANUAL_AT)
                .apply()
        } catch (_: Throwable) {
        }
    }

    /**
     * Immediately notifies the user when the PrivateDNS Guard monitor goes down,
     * with a 1-click "Restart Guard" action (and tap-to-restart) powered by RestartGuardActivity.
     */
    fun showGuardDownNotification(
        context: Context,
        reason: String,
        forceNotify: Boolean = true
    ) {
        ensureChannels(context)

        val dedupPrefs = context.getSharedPreferences(PREFS_ALERT_DEDUP, Context.MODE_PRIVATE)
        val lastAt = dedupPrefs.getLong(KEY_LAST_GUARD_DOWN_AT, 0L)
        val now = System.currentTimeMillis()
        if (!forceNotify && (now - lastAt) < MANUAL_ALERT_COOLDOWN_MS) {
            return
        }

        dedupPrefs.edit()
            .putLong(KEY_LAST_GUARD_DOWN_AT, now)
            .apply()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val restartIntent = Intent(context, RestartGuardActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingRestart = PendingIntent.getActivity(
            context,
            4,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpenApp = PendingIntent.getActivity(
            context,
            5,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundEnabled = try {
            SecurityManager(context).isAlertSoundEnabled()
        } catch (_: Throwable) {
            true
        }

        val fullMessage = "PrivateDNS Guard monitor stopped ($reason). Tap 'Restart Guard' to resume 1-minute protection immediately."

        val builder = NotificationCompat.Builder(context, CHANNEL_GUARD_DOWN_ID)
            .setContentTitle("PrivateDNS Guard Is Down!")
            .setContentText("Tap 'Restart Guard' to resume protection immediately.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(fullMessage))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingRestart)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .addAction(
                R.drawable.ic_launcher_foreground,
                "Restart Guard",
                pendingRestart
            )
            .addAction(
                R.drawable.ic_launcher_foreground,
                "Open App",
                pendingOpenApp
            )

        if (soundEnabled) {
            builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
        }

        try {
            nm.notify(NOTIFICATION_GUARD_DOWN_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    fun cancelGuardDownNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_GUARD_DOWN_ID)
            context.getSharedPreferences(PREFS_ALERT_DEDUP, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_GUARD_DOWN_AT)
                .apply()
        } catch (_: Throwable) {
        }
    }

    /**
     * Alerts the user immediately if the App Blocker Accessibility Service is turned off
     * or killed by an OEM (such as Honor MagicOS) while apps are actively blocked.
     */
    fun showAppBlockerDownNotification(
        context: Context,
        blockedAppCount: Int,
        forceNotify: Boolean = false
    ) {
        ensureChannels(context)

        val dedupPrefs = context.getSharedPreferences(PREFS_ALERT_DEDUP, Context.MODE_PRIVATE)
        val lastAt = dedupPrefs.getLong(KEY_LAST_APP_BLOCKER_DOWN_AT, 0L)
        val now = System.currentTimeMillis()
        if (!forceNotify && (now - lastAt) < MANUAL_ALERT_COOLDOWN_MS) {
            return
        }

        dedupPrefs.edit()
            .putLong(KEY_LAST_APP_BLOCKER_DOWN_AT, now)
            .apply()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val accessibilityIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pendingAccessibility = PendingIntent.getActivity(
            context,
            6,
            accessibilityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpenApp = PendingIntent.getActivity(
            context,
            7,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundEnabled = try {
            SecurityManager(context).isAlertSoundEnabled()
        } catch (_: Throwable) {
            true
        }

        val fullMessage = "App Blocker Accessibility Service was stopped while $blockedAppCount app(s) are blocked. " +
                "Tap 'Enable Service' to re-enable PrivateDNS Guard App Blocker."

        val builder = NotificationCompat.Builder(context, CHANNEL_APP_BLOCKER_DOWN_ID)
            .setContentTitle("App Blocker Service Is Down!")
            .setContentText("Tap 'Enable Service' to resume blocking $blockedAppCount app(s).")
            .setStyle(NotificationCompat.BigTextStyle().bigText(fullMessage))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingAccessibility)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .addAction(
                R.drawable.ic_launcher_foreground,
                "Enable Service",
                pendingAccessibility
            )
            .addAction(
                R.drawable.ic_launcher_foreground,
                "Open App",
                pendingOpenApp
            )

        if (soundEnabled) {
            builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
        }

        try {
            nm.notify(NOTIFICATION_APP_BLOCKER_DOWN_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    fun cancelAppBlockerDownNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_APP_BLOCKER_DOWN_ID)
            context.getSharedPreferences(PREFS_ALERT_DEDUP, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_APP_BLOCKER_DOWN_AT)
                .apply()
        } catch (_: Throwable) {
        }
    }
}

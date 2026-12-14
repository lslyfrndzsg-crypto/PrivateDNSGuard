package com.privatednsguard.data.repository

import android.Manifest
import android.app.AlarmManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.privatednsguard.data.db.AppDatabase
import com.privatednsguard.data.db.TamperEvent
import com.privatednsguard.data.model.DnsMode
import com.privatednsguard.data.model.DnsPolicyState
import com.privatednsguard.monitor.DnsMonitorEngine
import com.privatednsguard.monitor.DnsMonitorNotificationHelper
import com.privatednsguard.monitor.DnsSettingsGateway
import com.privatednsguard.monitor.ManualActionType
import com.privatednsguard.monitor.MonitorCheckResult
import com.privatednsguard.monitor.MonitorPolicySnapshot
import com.privatednsguard.monitor.SnoozeClockValidator
import com.privatednsguard.monitor.SystemDnsValues
import com.privatednsguard.receiver.DnsAdminReceiver
import com.privatednsguard.shizuku.ShizukuManager
import com.privatednsguard.util.OemReliabilityHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class DnsGuardRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val database = AppDatabase.getInstance(context)
    private val tamperDao = database.tamperDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enforcementMutex = Mutex()

    @Volatile
    private var monitorServiceRunning: Boolean = false

    private val _policyState = MutableStateFlow(DnsPolicyState())
    val policyState: StateFlow<DnsPolicyState> = _policyState.asStateFlow()

    private val settingsGateway = object : DnsSettingsGateway {
        override fun readPolicySnapshot(): MonitorPolicySnapshot {
            val remainingSnoozeSeconds = computeSafeRemainingSnoozeSeconds()

            return MonitorPolicySnapshot(
                isGuardEnabled = prefs.getBoolean(KEY_GUARD_ENABLED, false),
                isSnoozed = remainingSnoozeSeconds > 0L,
                snoozeRemainingSeconds = remainingSnoozeSeconds,
                targetMode = DnsMode.fromSystemValue(
                    prefs.getString(KEY_TARGET_MODE, DnsMode.HOSTNAME.systemValue)
                ),
                targetSpecifier = prefs.getString(KEY_TARGET_SPECIFIER, "dns.nextdns.io") ?: "dns.nextdns.io",
                hasSecureSettingsPermission = hasSecureSettingsPermission()
            )
        }

        override fun readActiveSystemDns(): SystemDnsValues {
            return SystemDnsValues(
                mode = readActiveSystemMode(),
                specifier = readActiveSystemSpecifier()
            )
        }

        override fun writeSystemDns(mode: DnsMode, specifier: String): Result<Unit> {
            return writeSystemDnsDirect(mode, specifier)
        }
    }

    private val monitorEngine = DnsMonitorEngine(settingsGateway)

    companion object {
        private const val PREFS_NAME = "dns_guard_policy"
        private const val KEY_GUARD_ENABLED = "key_guard_enabled"
        private const val KEY_TARGET_MODE = "key_target_mode"
        private const val KEY_TARGET_SPECIFIER = "key_target_specifier"
        private const val KEY_SNOOZE_UNTIL = "key_snooze_until"
        private const val KEY_SNOOZE_UNTIL_ELAPSED = "key_snooze_until_elapsed"
        private const val KEY_SNOOZE_BOOT_COUNT = "key_snooze_boot_count"

        private const val KEY_LAST_CHECK_AT = "key_last_check_at"
        private const val KEY_LAST_CHECK_MSG = "key_last_check_msg"
        private const val KEY_MANUAL_ACTION_REQUIRED = "key_manual_action_required"
        private const val KEY_MANUAL_ACTION_TYPE = "key_manual_action_type"
        private const val KEY_MANUAL_ACTION_TITLE = "key_manual_action_title"
        private const val KEY_MANUAL_ACTION_REASON = "key_manual_action_reason"
        private const val KEY_LAST_LOGGED_MANUAL_KEY = "key_last_logged_manual_key"
        private const val KEY_LAST_LOGGED_MANUAL_AT = "key_last_logged_manual_at"

        private const val MANUAL_LOG_DEDUP_MS = 15 * 60 * 1000L

        const val SETTINGS_PRIVATE_DNS_MODE = "private_dns_mode"
        const val SETTINGS_PRIVATE_DNS_SPECIFIER = "private_dns_specifier"

        @Volatile
        private var INSTANCE: DnsGuardRepository? = null

        fun getInstance(context: Context): DnsGuardRepository {
            return INSTANCE ?: synchronized(this) {
                val instance = DnsGuardRepository(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    init {
        refreshState()
        scope.launch {
            tamperDao.getEventCount().collectLatest { count ->
                _policyState.update { it.copy(blockedTamperCount = count) }
            }
        }
    }

    fun hasSecureSettingsPermission(): Boolean {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
    }

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                alarmManager?.canScheduleExactAlarms() ?: false
            } catch (_: Throwable) {
                false
            }
        } else {
            true
        }
    }

    fun readActiveSystemMode(): DnsMode {
        return try {
            val modeStr = Settings.Global.getString(context.contentResolver, SETTINGS_PRIVATE_DNS_MODE)
            DnsMode.fromSystemValue(modeStr)
        } catch (_: Throwable) {
            DnsMode.OPPORTUNISTIC
        }
    }

    fun readActiveSystemSpecifier(): String {
        return try {
            Settings.Global.getString(context.contentResolver, SETTINGS_PRIVATE_DNS_SPECIFIER) ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun isDeviceAdminActive(): Boolean {
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val component = ComponentName(context, DnsAdminReceiver::class.java)
            dpm.isAdminActive(component)
        } catch (_: Throwable) {
            false
        }
    }

    fun setMonitorServiceRunning(running: Boolean) {
        monitorServiceRunning = running
        if (running) {
            DnsMonitorNotificationHelper.cancelGuardDownNotification(context)
            val currentType = readManualActionType()
            if (currentType == ManualActionType.ENABLE_BACKGROUND_SERVICE) {
                clearManualActionState()
                DnsMonitorNotificationHelper.cancelManualActionNotification(context)
            }
        }
        refreshState()
    }

    fun isMonitorServiceRunning(): Boolean = monitorServiceRunning

    private fun readManualActionType(): ManualActionType? {
        val raw = prefs.getString(KEY_MANUAL_ACTION_TYPE, null) ?: return null
        return try {
            ManualActionType.valueOf(raw)
        } catch (_: Throwable) {
            null
        }
    }

    fun refreshState() {
        val hasPermission = hasSecureSettingsPermission()
        val isShizukuRunning = ShizukuManager.isShizukuRunning()
        val isShizukuGranted = ShizukuManager.hasShizukuPermission()
        val isDeviceAdmin = isDeviceAdminActive()

        val isGuardEnabled = prefs.getBoolean(KEY_GUARD_ENABLED, false)
        val targetModeStr = prefs.getString(KEY_TARGET_MODE, DnsMode.HOSTNAME.systemValue)
        val targetMode = DnsMode.fromSystemValue(targetModeStr)
        val targetSpecifier = prefs.getString(KEY_TARGET_SPECIFIER, "dns.nextdns.io") ?: "dns.nextdns.io"

        val activeMode = readActiveSystemMode()
        val activeSpecifier = readActiveSystemSpecifier()

        val remainingSnoozeSeconds = computeSafeRemainingSnoozeSeconds()

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isBatteryOptimizationIgnored = powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        val exactAlarmsAllowed = canScheduleExactAlarms()
        val notificationsEnabled = try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (_: Throwable) {
            true
        }
        val overlaysAllowed = OemReliabilityHelper.canDrawOverlays(context)

        val lastCheckAt = prefs.getLong(KEY_LAST_CHECK_AT, 0L)
        val lastCheckMsg = prefs.getString(KEY_LAST_CHECK_MSG, "Not checked yet") ?: "Not checked yet"
        val manualActionRequired = prefs.getBoolean(KEY_MANUAL_ACTION_REQUIRED, false)
        val manualActionType = if (manualActionRequired) readManualActionType() else null
        val manualActionTitle = if (manualActionRequired) prefs.getString(KEY_MANUAL_ACTION_TITLE, null) else null
        val manualActionReason = if (manualActionRequired) prefs.getString(KEY_MANUAL_ACTION_REASON, null) else null

        _policyState.update {
            it.copy(
                isGuardEnabled = isGuardEnabled,
                targetMode = targetMode,
                targetSpecifier = targetSpecifier,
                activeMode = activeMode,
                activeSpecifier = activeSpecifier,
                hasSecureSettingsPermission = hasPermission,
                isShizukuAvailable = isShizukuRunning,
                isShizukuGranted = isShizukuGranted,
                isDeviceAdminActive = isDeviceAdmin,
                isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                canScheduleExactAlarms = exactAlarmsAllowed,
                areNotificationsEnabled = notificationsEnabled,
                canDrawOverlays = overlaysAllowed,
                isMonitorServiceRunning = monitorServiceRunning,
                lastMonitorCheckAt = lastCheckAt,
                lastMonitorResultMessage = lastCheckMsg,
                manualActionRequired = manualActionRequired,
                manualActionType = manualActionType,
                manualActionTitle = manualActionTitle,
                manualActionReason = manualActionReason,
                snoozeRemainingSeconds = remainingSnoozeSeconds
            )
        }
    }

    fun setGuardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GUARD_ENABLED, enabled).commit()
        if (enabled) {
            // Cancel any active snooze when turning on
            cancelSnooze()
        } else {
            clearManualActionState()
            DnsMonitorNotificationHelper.cancelManualActionNotification(context)
            DnsMonitorNotificationHelper.cancelGuardDownNotification(context)
        }
        refreshState()
    }

    fun setTargetPolicy(mode: DnsMode, specifier: String) {
        prefs.edit()
            .putString(KEY_TARGET_MODE, mode.systemValue)
            .putString(KEY_TARGET_SPECIFIER, specifier.trim())
            .commit()
        refreshState()
    }

    /**
     * Reads whatever Private DNS setting is currently active in Android
     * (e.g. user manually configured NextDNS in Android Settings) and sets it as the locked policy!
     */
    fun adoptCurrentSystemDns(): Boolean {
        val currentMode = readActiveSystemMode()
        val currentSpecifier = readActiveSystemSpecifier()

        prefs.edit()
            .putString(KEY_TARGET_MODE, currentMode.systemValue)
            .putString(KEY_TARGET_SPECIFIER, currentSpecifier.trim())
            .commit()

        refreshState()
        return true
    }

    private fun writeSystemDnsDirect(mode: DnsMode, specifier: String): Result<Unit> {
        if (!hasSecureSettingsPermission()) {
            return Result.failure(SecurityException("WRITE_SECURE_SETTINGS permission is missing."))
        }

        return try {
            // Write specifier FIRST so Android never transitions into "hostname" mode with a stale/empty hostname
            if (mode == DnsMode.HOSTNAME) {
                Settings.Global.putString(
                    context.contentResolver,
                    SETTINGS_PRIVATE_DNS_SPECIFIER,
                    specifier.trim()
                )
            }
            Settings.Global.putString(
                context.contentResolver,
                SETTINGS_PRIVATE_DNS_MODE,
                mode.systemValue
            )
            Result.success(Unit)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun applyTargetDnsToSystem(): Result<Unit> = withContext(Dispatchers.IO) {
        val targetMode = policyState.value.targetMode
        val targetSpecifier = policyState.value.targetSpecifier

        val writeRes = writeSystemDnsDirect(targetMode, targetSpecifier)
        if (writeRes.isFailure) {
            refreshState()
            return@withContext writeRes
        }

        val activeMode = readActiveSystemMode()
        val activeSpecifier = readActiveSystemSpecifier()
        val verified = DnsMonitorEngine.isPolicyMatch(
            activeMode = activeMode,
            activeSpecifier = activeSpecifier,
            targetMode = targetMode,
            targetSpecifier = targetSpecifier
        )

        refreshState()
        if (verified) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Android did not retain the Private DNS setting. Manual check required."))
        }
    }

    /**
     * Unified 1-minute monitor check: checks Private DNS against target policy,
     * auto-fixes with read-back verification if drifted, logs audit events,
     * updates live telemetry, and notifies the user whenever manual action is required.
     */
    suspend fun runMonitorCheck(
        triggerSource: String = "monitor",
        notifyUser: Boolean = true
    ): MonitorCheckResult = withContext(Dispatchers.IO) {
        enforcementMutex.withLock {
            val now = System.currentTimeMillis()
            val result = monitorEngine.checkAndEnforce()

            when (result) {
                is MonitorCheckResult.GuardDisabled -> {
                    prefs.edit()
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putString(KEY_LAST_CHECK_MSG, "Guard disarmed")
                        .apply()
                    clearManualActionState()
                    DnsMonitorNotificationHelper.cancelManualActionNotification(context)
                }

                is MonitorCheckResult.Snoozed -> {
                    val mins = (result.remainingSeconds / 60) + 1
                    prefs.edit()
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putString(KEY_LAST_CHECK_MSG, "Paused ($mins min left)")
                        .apply()
                    DnsMonitorNotificationHelper.cancelManualActionNotification(context)
                }

                is MonitorCheckResult.Compliant -> {
                    val formatted = DnsMonitorEngine.formatDns(result.activeMode, result.activeSpecifier)
                    prefs.edit()
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putString(KEY_LAST_CHECK_MSG, "Verified OK: $formatted")
                        .apply()

                    // Clear any DNS/permission/config manual action once compliant.
                    // Keep ENABLE_BACKGROUND_SERVICE only if the foreground service is still down.
                    val currentType = readManualActionType()
                    if (currentType != ManualActionType.ENABLE_BACKGROUND_SERVICE || monitorServiceRunning) {
                        clearManualActionState()
                        DnsMonitorNotificationHelper.cancelManualActionNotification(context)
                    }
                }

                is MonitorCheckResult.AutoFixed -> {
                    val attemptedDesc = DnsMonitorEngine.formatDns(result.previousMode, result.previousSpecifier)
                    val restoredDesc = DnsMonitorEngine.formatDns(result.targetMode, result.targetSpecifier)

                    prefs.edit()
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putString(KEY_LAST_CHECK_MSG, "Auto-fixed: $attemptedDesc -> $restoredDesc")
                        .apply()

                    val currentType = readManualActionType()
                    if (currentType != ManualActionType.ENABLE_BACKGROUND_SERVICE || monitorServiceRunning) {
                        clearManualActionState()
                        DnsMonitorNotificationHelper.cancelManualActionNotification(context)
                    }

                    try {
                        val event = TamperEvent(
                            attemptedMode = result.previousMode.systemValue,
                            attemptedSpecifier = result.previousSpecifier,
                            revertedMode = result.targetMode.systemValue,
                            revertedSpecifier = result.targetSpecifier,
                            reverted = true,
                            message = "Detected DNS change ($attemptedDesc) via $triggerSource. Auto-restored to $restoredDesc."
                        )
                        tamperDao.insertEvent(event)
                    } catch (_: Throwable) {
                    }

                    if (notifyUser) {
                        DnsMonitorNotificationHelper.showTamperAutoFixedNotification(
                            context = context,
                            attempted = attemptedDesc,
                            restored = restoredDesc
                        )
                    }
                }

                is MonitorCheckResult.ManualActionRequired -> {
                    prefs.edit()
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putString(KEY_LAST_CHECK_MSG, result.title)
                        .putBoolean(KEY_MANUAL_ACTION_REQUIRED, true)
                        .putString(KEY_MANUAL_ACTION_TYPE, result.actionType.name)
                        .putString(KEY_MANUAL_ACTION_TITLE, result.title)
                        .putString(KEY_MANUAL_ACTION_REASON, result.message)
                        .apply()

                    logManualActionEventDedup(
                        key = "${result.actionType.name}:${result.activeMode.systemValue}:${result.activeSpecifier}",
                        attemptedMode = result.activeMode.systemValue,
                        attemptedSpecifier = result.activeSpecifier,
                        targetMode = result.targetMode.systemValue,
                        targetSpecifier = result.targetSpecifier,
                        message = "Manual action required ($triggerSource): ${result.message}"
                    )

                    if (notifyUser) {
                        DnsMonitorNotificationHelper.showManualActionRequiredNotification(
                            context = context,
                            actionType = result.actionType,
                            title = result.title,
                            message = result.message
                        )
                    }
                }
            }

            refreshState()
            result
        }
    }

    /**
     * Reports that Android OS/OEM blocked restarting the foreground monitor service from background.
     * The 1-minute AlarmManager monitor continues checking & fixing DNS, while alerting the user
     * to open the app / exempt battery optimizations so 24/7 continuous monitoring resumes.
     */
    fun reportBackgroundServiceBlocked(detail: String) {
        val title = "Monitor Service Stopped — Manual Action Required"
        val message = "Android blocked restarting the PrivateDNS Guard monitor service in the background ($detail). " +
                "1-minute backup checks are still attempting enforcement, but please open PrivateDNS Guard and set Battery to Unrestricted."

        prefs.edit()
            .putBoolean(KEY_MANUAL_ACTION_REQUIRED, true)
            .putString(KEY_MANUAL_ACTION_TYPE, ManualActionType.ENABLE_BACKGROUND_SERVICE.name)
            .putString(KEY_MANUAL_ACTION_TITLE, title)
            .putString(KEY_MANUAL_ACTION_REASON, message)
            .apply()

        scope.launch {
            val state = policyState.value
            logManualActionEventDedup(
                key = ManualActionType.ENABLE_BACKGROUND_SERVICE.name,
                attemptedMode = state.activeMode.systemValue,
                attemptedSpecifier = state.activeSpecifier,
                targetMode = state.targetMode.systemValue,
                targetSpecifier = state.targetSpecifier,
                message = message
            )
        }

        DnsMonitorNotificationHelper.showGuardDownNotification(
            context = context,
            reason = "Background restart blocked by Android ($detail)",
            forceNotify = false
        )
        refreshState()
    }

    private suspend fun logManualActionEventDedup(
        key: String,
        attemptedMode: String,
        attemptedSpecifier: String,
        targetMode: String,
        targetSpecifier: String,
        message: String
    ) {
        val now = System.currentTimeMillis()
        val lastKey = prefs.getString(KEY_LAST_LOGGED_MANUAL_KEY, null)
        val lastAt = prefs.getLong(KEY_LAST_LOGGED_MANUAL_AT, 0L)
        if (key == lastKey && (now - lastAt) < MANUAL_LOG_DEDUP_MS) {
            return
        }

        prefs.edit()
            .putString(KEY_LAST_LOGGED_MANUAL_KEY, key)
            .putLong(KEY_LAST_LOGGED_MANUAL_AT, now)
            .apply()

        try {
            tamperDao.insertEvent(
                TamperEvent(
                    attemptedMode = attemptedMode,
                    attemptedSpecifier = attemptedSpecifier,
                    revertedMode = targetMode,
                    revertedSpecifier = targetSpecifier,
                    reverted = false,
                    message = message
                )
            )
        } catch (_: Throwable) {
        }
    }

    private fun clearManualActionState() {
        prefs.edit()
            .putBoolean(KEY_MANUAL_ACTION_REQUIRED, false)
            .remove(KEY_MANUAL_ACTION_TYPE)
            .remove(KEY_MANUAL_ACTION_TITLE)
            .remove(KEY_MANUAL_ACTION_REASON)
            .remove(KEY_LAST_LOGGED_MANUAL_KEY)
            .remove(KEY_LAST_LOGGED_MANUAL_AT)
            .apply()
    }

    private fun readCurrentBootCount(): Int {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: Throwable) {
            -1
        }
    }

    private fun computeSafeRemainingSnoozeSeconds(): Long {
        val savedUntilWall = prefs.getLong(KEY_SNOOZE_UNTIL, 0L)
        val savedUntilElapsed = prefs.getLong(KEY_SNOOZE_UNTIL_ELAPSED, 0L)
        val savedBootCount = prefs.getInt(KEY_SNOOZE_BOOT_COUNT, -1)
        val remaining = SnoozeClockValidator.computeRemainingSnoozeSeconds(
            savedUntilWallMs = savedUntilWall,
            savedUntilElapsedMs = savedUntilElapsed,
            savedBootCount = savedBootCount,
            currentWallMs = System.currentTimeMillis(),
            currentElapsedMs = SystemClock.elapsedRealtime(),
            currentBootCount = readCurrentBootCount()
        )
        if (remaining <= 0L && (savedUntilWall > 0L || savedUntilElapsed > 0L)) {
            prefs.edit()
                .putLong(KEY_SNOOZE_UNTIL, 0L)
                .putLong(KEY_SNOOZE_UNTIL_ELAPSED, 0L)
                .putInt(KEY_SNOOZE_BOOT_COUNT, -1)
                .apply()
        }
        return remaining
    }

    fun snoozeProtection(durationMinutes: Int) {
        val clamped = durationMinutes.coerceIn(1, SnoozeClockValidator.MAX_SNOOZE_MINUTES)
        val durationMs = clamped * 60 * 1000L
        val untilWall = System.currentTimeMillis() + durationMs
        val untilElapsed = SystemClock.elapsedRealtime() + durationMs
        val bootCount = readCurrentBootCount()

        prefs.edit()
            .putLong(KEY_SNOOZE_UNTIL, untilWall)
            .putLong(KEY_SNOOZE_UNTIL_ELAPSED, untilElapsed)
            .putInt(KEY_SNOOZE_BOOT_COUNT, bootCount)
            .commit()
        DnsMonitorNotificationHelper.cancelManualActionNotification(context)
        refreshState()
    }

    fun cancelSnooze() {
        prefs.edit()
            .putLong(KEY_SNOOZE_UNTIL, 0L)
            .putLong(KEY_SNOOZE_UNTIL_ELAPSED, 0L)
            .putInt(KEY_SNOOZE_BOOT_COUNT, -1)
            .commit()
        refreshState()
    }

    fun isSnoozed(): Boolean {
        return computeSafeRemainingSnoozeSeconds() > 0L
    }

    fun getRemainingSnoozeSeconds(): Long {
        return computeSafeRemainingSnoozeSeconds()
    }

    /**
     * Verifies App Blocker Accessibility Service is still alive whenever apps are actively blocked.
     * Immediately notifies the user if an OEM (such as Honor MagicOS) killed or disabled it.
     */
    fun checkAppBlockerServiceHealth() {
        try {
            val appBlockerRepo = AppBlockerRepository.getInstance(context)
            appBlockerRepo.refreshState()
            val blockerState = appBlockerRepo.blockerState.value
            if (blockerState.isBlockerEnabled &&
                blockerState.blockedPackages.isNotEmpty() &&
                !blockerState.isAccessibilityServiceEnabled
            ) {
                DnsMonitorNotificationHelper.showAppBlockerDownNotification(
                    context = context,
                    blockedAppCount = blockerState.blockedPackages.size,
                    forceNotify = false
                )
            } else {
                DnsMonitorNotificationHelper.cancelAppBlockerDownNotification(context)
            }
        } catch (_: Throwable) {
        }
    }

    suspend fun clearTamperLogs() = withContext(Dispatchers.IO) {
        tamperDao.clearAll()
    }

    fun getAllTamperEvents() = tamperDao.getAllEvents()
}

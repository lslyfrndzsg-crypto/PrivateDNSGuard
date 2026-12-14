package com.privatednsguard.monitor

import com.privatednsguard.data.model.DnsMode

enum class ManualActionType {
    GRANT_PERMISSION,
    FIX_SYSTEM_DNS,
    FIX_POLICY_CONFIG,
    ENABLE_BACKGROUND_SERVICE
}

sealed class MonitorCheckResult {
    data object GuardDisabled : MonitorCheckResult()

    data class Snoozed(val remainingSeconds: Long) : MonitorCheckResult()

    data class Compliant(
        val activeMode: DnsMode,
        val activeSpecifier: String
    ) : MonitorCheckResult()

    data class AutoFixed(
        val previousMode: DnsMode,
        val previousSpecifier: String,
        val targetMode: DnsMode,
        val targetSpecifier: String
    ) : MonitorCheckResult()

    data class ManualActionRequired(
        val actionType: ManualActionType,
        val title: String,
        val message: String,
        val activeMode: DnsMode,
        val activeSpecifier: String,
        val targetMode: DnsMode,
        val targetSpecifier: String
    ) : MonitorCheckResult()
}

data class MonitorPolicySnapshot(
    val isGuardEnabled: Boolean,
    val isSnoozed: Boolean,
    val snoozeRemainingSeconds: Long,
    val targetMode: DnsMode,
    val targetSpecifier: String,
    val hasSecureSettingsPermission: Boolean
)

data class SystemDnsValues(
    val mode: DnsMode,
    val specifier: String
)

interface DnsSettingsGateway {
    fun readPolicySnapshot(): MonitorPolicySnapshot
    fun readActiveSystemDns(): SystemDnsValues
    fun writeSystemDns(mode: DnsMode, specifier: String): Result<Unit>
}

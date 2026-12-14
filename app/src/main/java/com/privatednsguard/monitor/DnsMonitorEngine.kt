package com.privatednsguard.monitor

import com.privatednsguard.data.model.DnsMode
import com.privatednsguard.data.model.DnsValidation
import com.privatednsguard.data.model.ValidationResult

/**
 * Pure, deterministic enforcement engine shared by the 1-minute foreground monitor service,
 * the 1-minute AlarmManager heartbeat receiver, WorkManager health checks, and manual checks.
 *
 * Guarantees:
 * 1. Validates target policy before attempting writes.
 * 2. Detects missing WRITE_SECURE_SETTINGS permission and reports manual action required.
 * 3. Writes specifier before mode (handled by gateway) and verifies the write by reading back.
 * 4. Reports manual action required if writing throws or Android rejects/ignores the change.
 */
class DnsMonitorEngine(
    private val gateway: DnsSettingsGateway
) {

    fun checkAndEnforce(): MonitorCheckResult {
        val policy = gateway.readPolicySnapshot()

        if (!policy.isGuardEnabled) {
            return MonitorCheckResult.GuardDisabled
        }

        if (policy.isSnoozed) {
            return MonitorCheckResult.Snoozed(policy.snoozeRemainingSeconds)
        }

        val active = gateway.readActiveSystemDns()

        // Validate target policy configuration
        if (policy.targetMode == DnsMode.HOSTNAME) {
            val validation = DnsValidation.validateDoTHostname(policy.targetSpecifier)
            if (validation is ValidationResult.Invalid) {
                return MonitorCheckResult.ManualActionRequired(
                    actionType = ManualActionType.FIX_POLICY_CONFIG,
                    title = "Invalid DNS Target Policy",
                    message = "Target Private DNS hostname is invalid (${validation.reason}). Open PrivateDNS Guard to fix your DNS policy.",
                    activeMode = active.mode,
                    activeSpecifier = active.specifier,
                    targetMode = policy.targetMode,
                    targetSpecifier = policy.targetSpecifier
                )
            }
        }

        val matchesTarget = isPolicyMatch(
            activeMode = active.mode,
            activeSpecifier = active.specifier,
            targetMode = policy.targetMode,
            targetSpecifier = policy.targetSpecifier
        )

        if (matchesTarget) {
            // Even when compliant, warn if permission was revoked so user knows auto-fix won't work if tampered
            if (!policy.hasSecureSettingsPermission) {
                return MonitorCheckResult.ManualActionRequired(
                    actionType = ManualActionType.GRANT_PERMISSION,
                    title = "Permission Lost: Manual Action Needed",
                    message = "WRITE_SECURE_SETTINGS permission is missing. Private DNS currently matches, but auto-fix is unavailable until permission is re-granted via Shizuku or ADB.",
                    activeMode = active.mode,
                    activeSpecifier = active.specifier,
                    targetMode = policy.targetMode,
                    targetSpecifier = policy.targetSpecifier
                )
            }

            return MonitorCheckResult.Compliant(
                activeMode = active.mode,
                activeSpecifier = active.specifier
            )
        }

        // Mismatch detected! Check permission first.
        if (!policy.hasSecureSettingsPermission) {
            return MonitorCheckResult.ManualActionRequired(
                actionType = ManualActionType.GRANT_PERMISSION,
                title = "DNS Changed — Manual Action Required",
                message = "Private DNS drifted to ${formatDns(active.mode, active.specifier)}, but WRITE_SECURE_SETTINGS permission is missing. Re-grant permission via Shizuku/ADB or restore ${formatDns(policy.targetMode, policy.targetSpecifier)} manually in Android Settings.",
                activeMode = active.mode,
                activeSpecifier = active.specifier,
                targetMode = policy.targetMode,
                targetSpecifier = policy.targetSpecifier
            )
        }

        // Attempt automatic fix
        val writeResult = gateway.writeSystemDns(policy.targetMode, policy.targetSpecifier)
        if (writeResult.isFailure) {
            val errorMsg = writeResult.exceptionOrNull()?.message ?: "Unknown write error"
            return MonitorCheckResult.ManualActionRequired(
                actionType = ManualActionType.FIX_SYSTEM_DNS,
                title = "Auto-Fix Failed — Manual Action Required",
                message = "Detected Private DNS change to ${formatDns(active.mode, active.specifier)}, but Android blocked restoring ${formatDns(policy.targetMode, policy.targetSpecifier)} ($errorMsg). Please fix Private DNS manually in Android Settings.",
                activeMode = active.mode,
                activeSpecifier = active.specifier,
                targetMode = policy.targetMode,
                targetSpecifier = policy.targetSpecifier
            )
        }

        // Read back system settings to confirm Android actually applied the fix
        val verified = gateway.readActiveSystemDns()
        val verifiedMatch = isPolicyMatch(
            activeMode = verified.mode,
            activeSpecifier = verified.specifier,
            targetMode = policy.targetMode,
            targetSpecifier = policy.targetSpecifier
        )

        if (!verifiedMatch) {
            return MonitorCheckResult.ManualActionRequired(
                actionType = ManualActionType.FIX_SYSTEM_DNS,
                title = "DNS Fix Not Applied — Manual Action Required",
                message = "Attempted to restore ${formatDns(policy.targetMode, policy.targetSpecifier)}, but Android still reports ${formatDns(verified.mode, verified.specifier)}. Check device restrictions or update Private DNS manually in Android Settings.",
                activeMode = verified.mode,
                activeSpecifier = verified.specifier,
                targetMode = policy.targetMode,
                targetSpecifier = policy.targetSpecifier
            )
        }

        return MonitorCheckResult.AutoFixed(
            previousMode = active.mode,
            previousSpecifier = active.specifier,
            targetMode = policy.targetMode,
            targetSpecifier = policy.targetSpecifier
        )
    }

    companion object {
        fun isPolicyMatch(
            activeMode: DnsMode,
            activeSpecifier: String,
            targetMode: DnsMode,
            targetSpecifier: String
        ): Boolean {
            if (activeMode != targetMode) return false
            if (targetMode == DnsMode.HOSTNAME) {
                return activeSpecifier.trim().equals(targetSpecifier.trim(), ignoreCase = true)
            }
            return true
        }

        fun formatDns(mode: DnsMode, specifier: String): String {
            return if (mode == DnsMode.HOSTNAME) {
                specifier.ifBlank { "Strict Private DNS (empty)" }
            } else {
                mode.displayName
            }
        }
    }
}

package com.privatednsguard

import com.privatednsguard.data.model.DnsMode
import com.privatednsguard.data.model.DnsPolicyState
import com.privatednsguard.data.model.GuardStatus
import com.privatednsguard.monitor.DnsMonitorEngine
import com.privatednsguard.monitor.DnsSettingsGateway
import com.privatednsguard.monitor.ManualActionType
import com.privatednsguard.monitor.MonitorCheckResult
import com.privatednsguard.monitor.MonitorPolicySnapshot
import com.privatednsguard.monitor.SystemDnsValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsMonitorEngineTest {

    private class FakeDnsSettingsGateway(
        var policy: MonitorPolicySnapshot,
        var activeDns: SystemDnsValues,
        var writeResult: Result<Unit> = Result.success(Unit),
        var applyWriteToActive: Boolean = true
    ) : DnsSettingsGateway {
        var writeCallCount = 0
        var lastWrittenMode: DnsMode? = null
        var lastWrittenSpecifier: String? = null

        override fun readPolicySnapshot(): MonitorPolicySnapshot = policy

        override fun readActiveSystemDns(): SystemDnsValues = activeDns

        override fun writeSystemDns(mode: DnsMode, specifier: String): Result<Unit> {
            writeCallCount++
            lastWrittenMode = mode
            lastWrittenSpecifier = specifier
            if (writeResult.isSuccess && applyWriteToActive) {
                activeDns = SystemDnsValues(
                    mode = mode,
                    specifier = if (mode == DnsMode.HOSTNAME) specifier else activeDns.specifier
                )
            }
            return writeResult
        }
    }

    @Test
    fun guardDisabled_returnsGuardDisabledWithoutWriting() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = false,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.OFF, "")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertEquals(MonitorCheckResult.GuardDisabled, result)
        assertEquals(0, gateway.writeCallCount)
    }

    @Test
    fun guardSnoozed_returnsSnoozedWithoutWriting() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = true,
                snoozeRemainingSeconds = 420L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.OFF, "")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.Snoozed)
        assertEquals(420L, (result as MonitorCheckResult.Snoozed).remainingSeconds)
        assertEquals(0, gateway.writeCallCount)
    }

    @Test
    fun compliantPolicy_returnsCompliantWithoutWriting() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.HOSTNAME, "DNS.NEXTDNS.IO")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.Compliant)
        assertEquals(0, gateway.writeCallCount)
    }

    @Test
    fun driftedDnsWithPermission_autoFixesAndVerifies() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.quad9.net",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.OFF, "")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.AutoFixed)
        val fixed = result as MonitorCheckResult.AutoFixed
        assertEquals(DnsMode.OFF, fixed.previousMode)
        assertEquals(DnsMode.HOSTNAME, fixed.targetMode)
        assertEquals("dns.quad9.net", fixed.targetSpecifier)
        assertEquals(1, gateway.writeCallCount)
        assertEquals(DnsMode.HOSTNAME, gateway.activeDns.mode)
        assertEquals("dns.quad9.net", gateway.activeDns.specifier)
    }

    @Test
    fun driftedDnsWithoutPermission_reportsManualActionGrantPermission() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = false
            ),
            activeDns = SystemDnsValues(DnsMode.OPPORTUNISTIC, "")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.ManualActionRequired)
        val manual = result as MonitorCheckResult.ManualActionRequired
        assertEquals(ManualActionType.GRANT_PERMISSION, manual.actionType)
        assertEquals(0, gateway.writeCallCount)
    }

    @Test
    fun compliantDnsWithoutPermission_warnsManualActionGrantPermission() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = false
            ),
            activeDns = SystemDnsValues(DnsMode.HOSTNAME, "dns.nextdns.io")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.ManualActionRequired)
        assertEquals(
            ManualActionType.GRANT_PERMISSION,
            (result as MonitorCheckResult.ManualActionRequired).actionType
        )
    }

    @Test
    fun writeException_reportsManualActionFixSystemDns() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.OFF, ""),
            writeResult = Result.failure(SecurityException("Blocked by MDM"))
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.ManualActionRequired)
        val manual = result as MonitorCheckResult.ManualActionRequired
        assertEquals(ManualActionType.FIX_SYSTEM_DNS, manual.actionType)
        assertEquals(1, gateway.writeCallCount)
    }

    @Test
    fun readBackVerificationFails_reportsManualActionFixSystemDns() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "dns.nextdns.io",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.OFF, ""),
            writeResult = Result.success(Unit),
            applyWriteToActive = false // Simulates OS silently ignoring write
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.ManualActionRequired)
        val manual = result as MonitorCheckResult.ManualActionRequired
        assertEquals(ManualActionType.FIX_SYSTEM_DNS, manual.actionType)
        assertEquals(1, gateway.writeCallCount)
    }

    @Test
    fun invalidTargetHostname_reportsManualActionFixPolicyConfig() {
        val gateway = FakeDnsSettingsGateway(
            policy = MonitorPolicySnapshot(
                isGuardEnabled = true,
                isSnoozed = false,
                snoozeRemainingSeconds = 0L,
                targetMode = DnsMode.HOSTNAME,
                targetSpecifier = "https://invalid-url/path",
                hasSecureSettingsPermission = true
            ),
            activeDns = SystemDnsValues(DnsMode.OFF, "")
        )

        val result = DnsMonitorEngine(gateway).checkAndEnforce()
        assertTrue(result is MonitorCheckResult.ManualActionRequired)
        assertEquals(
            ManualActionType.FIX_POLICY_CONFIG,
            (result as MonitorCheckResult.ManualActionRequired).actionType
        )
        assertEquals(0, gateway.writeCallCount)
    }

    @Test
    fun policyStateStatus_reflectsManualActionRequired() {
        val state = DnsPolicyState(
            isGuardEnabled = true,
            hasSecureSettingsPermission = true,
            manualActionRequired = true,
            manualActionType = ManualActionType.FIX_SYSTEM_DNS,
            activeMode = DnsMode.OFF,
            targetMode = DnsMode.HOSTNAME,
            targetSpecifier = "dns.nextdns.io"
        )
        assertEquals(GuardStatus.MANUAL_ACTION_REQUIRED, state.status)
    }
}

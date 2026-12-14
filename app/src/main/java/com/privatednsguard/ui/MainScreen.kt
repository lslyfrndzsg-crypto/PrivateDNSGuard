package com.privatednsguard.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.privatednsguard.data.repository.AppBlockerRepository
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.data.security.SecurityManager
import com.privatednsguard.monitor.MonitorCheckResult
import com.privatednsguard.service.PrivateDnsWatchdogService
import com.privatednsguard.ui.screens.AppBlockerScreen
import com.privatednsguard.ui.screens.AuditLogsScreen
import com.privatednsguard.ui.screens.DnsConfigScreen
import com.privatednsguard.ui.screens.HomeScreen
import com.privatednsguard.ui.screens.SecuritySettingsScreen
import com.privatednsguard.ui.screens.SetupWizardScreen
import com.privatednsguard.ui.theme.DarkBackground
import com.privatednsguard.ui.theme.DarkBorder
import com.privatednsguard.ui.theme.DarkSurface
import com.privatednsguard.ui.theme.GuardGreen
import com.privatednsguard.ui.theme.TextSecondary
import kotlinx.coroutines.launch

enum class NavTab(val title: String, val icon: ImageVector) {
    HOME("Guard", Icons.Default.Shield),
    APPS("Apps", Icons.Default.Block),
    CONFIG("DNS", Icons.Default.Dns),
    LOGS("Logs", Icons.Default.History),
    SECURITY("Security", Icons.Default.Security)
}

@Composable
fun MainScreen(
    repository: DnsGuardRepository,
    appBlockerRepository: AppBlockerRepository,
    securityManager: SecurityManager,
    context: android.content.Context
) {
    var selectedTab by remember { mutableStateOf(NavTab.HOME) }
    var isSetupWizardOpen by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val policyState by repository.policyState.collectAsState()
    val appBlockerState by appBlockerRepository.blockerState.collectAsState()

    Scaffold(
        containerColor = DarkBackground,
        bottomBar = {
            if (!isSetupWizardOpen) {
                Column {
                    HorizontalDivider(thickness = 1.dp, color = DarkBorder.copy(alpha = 0.7f))
                    NavigationBar(
                        containerColor = DarkSurface,
                        tonalElevation = 0.dp
                    ) {
                        NavTab.entries.forEach { tab ->
                            val selected = (selectedTab == tab)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.title
                                    )
                                },
                                label = {
                                    Text(
                                        text = tab.title,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                },
                                alwaysShowLabel = true,
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = GuardGreen,
                                    selectedTextColor = GuardGreen,
                                    indicatorColor = GuardGreen.copy(alpha = 0.16f),
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isSetupWizardOpen) {
                SetupWizardScreen(
                    state = policyState,
                    repository = repository,
                    onBack = { isSetupWizardOpen = false }
                )
            } else {
                when (selectedTab) {
                    NavTab.HOME -> {
                        HomeScreen(
                            state = policyState,
                            appBlockerState = appBlockerState,
                            securityManager = securityManager,
                            onToggleGuard = { enabled ->
                                repository.setGuardEnabled(enabled)
                                if (enabled) {
                                    PrivateDnsWatchdogService.start(context)
                                } else {
                                    PrivateDnsWatchdogService.stop(context)
                                }
                            },
                            onAdoptCurrentSystemDns = {
                                repository.adoptCurrentSystemDns()
                                repository.setGuardEnabled(true)
                                PrivateDnsWatchdogService.start(context)
                            },
                            onSnoozeSelected = { minutes ->
                                repository.snoozeProtection(minutes)
                                PrivateDnsWatchdogService.update(context)
                            },
                            onCancelSnooze = {
                                repository.cancelSnooze()
                                PrivateDnsWatchdogService.update(context)
                            },
                            onCheckNow = {
                                coroutineScope.launch {
                                    val result = repository.runMonitorCheck(
                                        triggerSource = "manual_ui",
                                        notifyUser = true
                                    )
                                    PrivateDnsWatchdogService.refreshStatusNotificationDirect(context)
                                    val toastMsg = when (result) {
                                        is MonitorCheckResult.Compliant -> "Private DNS verified OK!"
                                        is MonitorCheckResult.AutoFixed -> "Drift detected and auto-fixed!"
                                        is MonitorCheckResult.ManualActionRequired -> result.title
                                        is MonitorCheckResult.Snoozed -> "Guard is currently paused."
                                        is MonitorCheckResult.GuardDisabled -> "Guard is disarmed."
                                    }
                                    Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRestartMonitor = {
                                if (repository.policyState.value.isGuardEnabled) {
                                    PrivateDnsWatchdogService.start(context, reportIfBlocked = false)
                                    Toast.makeText(context, "1-minute monitor service restarted.", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onNavigateToSetup = { isSetupWizardOpen = true },
                            onNavigateToLogs = { selectedTab = NavTab.LOGS },
                            onNavigateToConfig = { selectedTab = NavTab.CONFIG },
                            onNavigateToApps = { selectedTab = NavTab.APPS }
                        )
                    }
                    NavTab.APPS -> {
                        AppBlockerScreen(
                            repository = appBlockerRepository,
                            securityManager = securityManager
                        )
                    }
                    NavTab.CONFIG -> {
                        DnsConfigScreen(
                            state = policyState,
                            repository = repository,
                            securityManager = securityManager
                        )
                    }
                    NavTab.LOGS -> {
                        AuditLogsScreen(
                            repository = repository
                        )
                    }
                    NavTab.SECURITY -> {
                        SecuritySettingsScreen(
                            state = policyState,
                            securityManager = securityManager,
                            onNavigateToSetup = { isSetupWizardOpen = true }
                        )
                    }
                }
            }
        }
    }
}

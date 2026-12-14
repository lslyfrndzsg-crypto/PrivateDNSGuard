package com.privatednsguard.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.privatednsguard.data.model.AppBlockerState
import com.privatednsguard.data.model.DnsMode
import com.privatednsguard.data.model.DnsPolicyState
import com.privatednsguard.data.model.GuardStatus
import com.privatednsguard.data.security.SecurityManager
import com.privatednsguard.monitor.ManualActionType
import com.privatednsguard.ui.components.ActionBannerCard
import com.privatednsguard.ui.components.GuardDimens
import com.privatednsguard.ui.components.GuardSwitch
import com.privatednsguard.ui.components.PinAuthDialog
import com.privatednsguard.ui.components.ScreenHeader
import com.privatednsguard.ui.components.SectionCard
import com.privatednsguard.ui.components.SectionLabel
import com.privatednsguard.ui.components.SnoozeDialog
import com.privatednsguard.ui.components.StatusPill
import com.privatednsguard.ui.theme.DarkBorder
import com.privatednsguard.ui.theme.DarkSurface
import com.privatednsguard.ui.theme.DarkSurfaceElevated
import com.privatednsguard.ui.theme.GuardAmber
import com.privatednsguard.ui.theme.GuardAmberGlow
import com.privatednsguard.ui.theme.GuardBlue
import com.privatednsguard.ui.theme.GuardBlueGlow
import com.privatednsguard.ui.theme.GuardGreen
import com.privatednsguard.ui.theme.GuardGreenGlow
import com.privatednsguard.ui.theme.GuardRed
import com.privatednsguard.ui.theme.GuardRedGlow
import com.privatednsguard.ui.theme.OnAccent
import com.privatednsguard.ui.theme.OnDanger
import com.privatednsguard.ui.theme.TextMuted
import com.privatednsguard.ui.theme.TextPrimary
import com.privatednsguard.ui.theme.TextSecondary
import com.privatednsguard.util.OemReliabilityHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    state: DnsPolicyState,
    appBlockerState: AppBlockerState,
    securityManager: SecurityManager,
    onToggleGuard: (Boolean) -> Unit,
    onAdoptCurrentSystemDns: () -> Unit,
    onSnoozeSelected: (Int) -> Unit,
    onCancelSnooze: () -> Unit,
    onCheckNow: () -> Unit,
    onRestartMonitor: () -> Unit,
    onNavigateToSetup: () -> Unit,
    onNavigateToLogs: () -> Unit,
    onNavigateToConfig: () -> Unit,
    onNavigateToApps: () -> Unit
) {
    val context = LocalContext.current
    var showPinDialogForToggleOff by remember { mutableStateOf(false) }
    var showPinDialogForSnooze by remember { mutableStateOf(false) }
    var showSnoozeDialog by remember { mutableStateOf(false) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val statusColor by animateColorAsState(
        targetValue = when (state.status) {
            GuardStatus.PROTECTED -> GuardGreen
            GuardStatus.SNOOZED -> GuardAmber
            GuardStatus.TAMPER_DETECTED -> GuardRed
            GuardStatus.MANUAL_ACTION_REQUIRED -> GuardRed
            GuardStatus.PERMISSION_REQUIRED -> GuardBlue
            GuardStatus.UNPROTECTED -> TextMuted
        },
        label = "statusColor"
    )

    val glowColor = when (state.status) {
        GuardStatus.PROTECTED -> GuardGreenGlow
        GuardStatus.SNOOZED -> GuardAmberGlow
        GuardStatus.TAMPER_DETECTED -> GuardRedGlow
        GuardStatus.MANUAL_ACTION_REQUIRED -> GuardRedGlow
        GuardStatus.PERMISSION_REQUIRED -> GuardBlueGlow
        GuardStatus.UNPROTECTED -> Color.Transparent
    }

    val statusPillText = when (state.status) {
        GuardStatus.PROTECTED -> "Protected"
        GuardStatus.SNOOZED -> "Paused"
        GuardStatus.TAMPER_DETECTED -> "Reverting"
        GuardStatus.MANUAL_ACTION_REQUIRED -> "Action Needed"
        GuardStatus.PERMISSION_REQUIRED -> "Setup Needed"
        GuardStatus.UNPROTECTED -> "Disarmed"
    }

    val statusTitle = when (state.status) {
        GuardStatus.PROTECTED -> "GUARD ACTIVE & LOCKED"
        GuardStatus.SNOOZED -> "PROTECTION PAUSED"
        GuardStatus.TAMPER_DETECTED -> "TAMPER BLOCKED & REVERTING"
        GuardStatus.MANUAL_ACTION_REQUIRED -> "MANUAL ACTION REQUIRED"
        GuardStatus.PERMISSION_REQUIRED -> "PERMISSION REQUIRED"
        GuardStatus.UNPROTECTED -> "GUARD DISARMED"
    }

    val statusSubtitle = when (state.status) {
        GuardStatus.PROTECTED -> "Android Private DNS is monitored every 1 min and locked."
        GuardStatus.SNOOZED -> "${state.snoozeRemainingSeconds / 60 + 1} minutes remaining before auto-relock."
        GuardStatus.TAMPER_DETECTED -> "Unauthorized change caught. Restoring target policy."
        GuardStatus.MANUAL_ACTION_REQUIRED -> state.manualActionTitle ?: "Automatic fix needs manual intervention."
        GuardStatus.PERMISSION_REQUIRED -> "Grant WRITE_SECURE_SETTINGS to lock Private DNS."
        GuardStatus.UNPROTECTED -> "Private DNS can currently be changed in Android settings."
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                horizontal = GuardDimens.ScreenHorizontalPadding,
                vertical = GuardDimens.ScreenVerticalPadding
            ),
        verticalArrangement = Arrangement.spacedBy(GuardDimens.SectionSpacing)
    ) {
        // Unified Screen Header
        ScreenHeader(
            title = "PrivateDNS Guard",
            subtitle = "Private DNS & App Protection",
            trailing = {
                StatusPill(text = statusPillText, color = statusColor)
            }
        )

        // Single prioritized top banner so the Hero Shield stays immediately visible above the fold
        AnimatedVisibility(visible = state.isGuardEnabled && state.manualActionRequired) {
            SectionCard(
                borderColor = GuardRed,
                borderWidth = 1.5.dp,
                containerColor = DarkSurfaceElevated,
                contentPadding = 16.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(GuardRed.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Manual Action Required",
                            tint = GuardRed,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.manualActionTitle ?: "Manual Action Required",
                            style = MaterialTheme.typography.titleLarge,
                            color = GuardRed,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = state.manualActionReason ?: "PrivateDNS Guard could not automatically repair the setting.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val primaryLabel = when (state.manualActionType) {
                        ManualActionType.GRANT_PERMISSION -> "Grant Permission"
                        ManualActionType.FIX_SYSTEM_DNS -> "Network Settings"
                        ManualActionType.FIX_POLICY_CONFIG -> "Fix Policy"
                        ManualActionType.ENABLE_BACKGROUND_SERVICE -> "Restart Monitor"
                        null -> "Open Setup"
                    }

                    Button(
                        onClick = {
                            when (state.manualActionType) {
                                ManualActionType.GRANT_PERMISSION -> onNavigateToSetup()
                                ManualActionType.FIX_SYSTEM_DNS -> {
                                    try {
                                        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                                    } catch (_: Throwable) {
                                    }
                                }
                                ManualActionType.FIX_POLICY_CONFIG -> onNavigateToConfig()
                                ManualActionType.ENABLE_BACKGROUND_SERVICE -> onRestartMonitor()
                                null -> onNavigateToSetup()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardRed),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(primaryLabel, color = OnDanger, fontWeight = FontWeight.Bold, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = onCheckNow,
                        modifier = Modifier.height(44.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                        border = BorderStroke(1.dp, DarkBorder),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Re-check", maxLines = 1)
                    }
                }
            }
        }

        AnimatedVisibility(visible = !state.hasSecureSettingsPermission && !(state.isGuardEnabled && state.manualActionRequired)) {
            ActionBannerCard(
                icon = Icons.Default.Warning,
                accentColor = GuardBlue,
                title = "Permission Required",
                description = "Tap to grant WRITE_SECURE_SETTINGS via 1-tap Shizuku or ADB.",
                onClick = onNavigateToSetup
            )
        }

        // Hero Security Status Card
        SectionCard(
            borderColor = statusColor.copy(alpha = 0.6f),
            borderWidth = 1.5.dp,
            contentPadding = 22.dp
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(86.dp)
                        .clip(CircleShape)
                        .background(glowColor)
                        .border(2.dp, statusColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (state.isGuardEnabled) Icons.Default.Shield else Icons.Default.Lock,
                        contentDescription = "Shield",
                        tint = statusColor,
                        modifier = Modifier.size(42.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = statusColor,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = statusSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Master Toggle Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(GuardDimens.InnerCorner))
                        .background(DarkSurfaceElevated)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "DNS Guard Protection",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (state.isGuardEnabled) "1-min auto-revert enabled" else "Protection turned off",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.isGuardEnabled) GuardGreen else TextMuted
                        )
                    }

                    GuardSwitch(
                        checked = state.isGuardEnabled,
                        onCheckedChange = { willEnable ->
                            if (willEnable) {
                                onToggleGuard(true)
                            } else if (securityManager.isPinSet()) {
                                showPinDialogForToggleOff = true
                            } else {
                                onToggleGuard(false)
                            }
                        }
                    )
                }

                // Snooze / Pause Button
                if (state.isGuardEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    if (state.snoozeRemainingSeconds > 0) {
                        OutlinedButton(
                            onClick = onCancelSnooze,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = GuardAmber),
                            border = BorderStroke(1.dp, GuardAmber),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Resume Protection Now", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                if (securityManager.isPinSet()) {
                                    showPinDialogForSnooze = true
                                } else {
                                    showSnoozeDialog = true
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                            border = BorderStroke(1.dp, DarkBorder),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.HourglassTop,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pause for Captive Portal / Wi-Fi", fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Quick Overview Row (Tamper Stats + App Blocker)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricTileCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.History,
                accentColor = if (state.blockedTamperCount > 0) GuardAmber else GuardGreen,
                value = "${state.blockedTamperCount}",
                label = "Tamper Blocked",
                sublabel = "View audit logs",
                onClick = onNavigateToLogs
            )

            val appsActive = appBlockerState.isBlockerEnabled && appBlockerState.isAccessibilityServiceEnabled
            MetricTileCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Block,
                accentColor = when {
                    appsActive && appBlockerState.blockedPackages.isNotEmpty() -> GuardGreen
                    appBlockerState.blockedPackages.isNotEmpty() -> GuardAmber
                    else -> GuardBlue
                },
                value = "${appBlockerState.blockedPackages.size}",
                label = "Blocked Apps",
                sublabel = when {
                    appsActive -> "${appBlockerState.blockedLaunchCount} launches blocked"
                    appBlockerState.blockedPackages.isNotEmpty() -> "Enable service"
                    else -> "Tap to block apps"
                },
                onClick = onNavigateToApps
            )
        }

        // 1-Minute Monitor Service & System Readiness Card
        SectionLabel("Background Monitoring")
        SectionCard(
            borderColor = when {
                !state.isGuardEnabled -> DarkBorder
                state.manualActionRequired -> GuardRed.copy(alpha = 0.7f)
                state.isMonitorServiceRunning -> GuardGreen.copy(alpha = 0.55f)
                else -> GuardAmber.copy(alpha = 0.7f)
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = "1-Minute Monitor",
                        tint = when {
                            !state.isGuardEnabled -> TextMuted
                            state.manualActionRequired -> GuardRed
                            state.isMonitorServiceRunning -> GuardGreen
                            else -> GuardAmber
                        },
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "1-Minute Monitor",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }

                StatusPill(
                    text = when {
                        !state.isGuardEnabled -> "Stopped"
                        state.isMonitorServiceRunning -> "Live • 1m"
                        else -> "Backup Alarm"
                    },
                    color = when {
                        !state.isGuardEnabled -> TextMuted
                        state.isMonitorServiceRunning -> GuardGreen
                        else -> GuardAmber
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            val lastCheckText = if (state.lastMonitorCheckAt > 0L) {
                "Last check ${timeFormat.format(Date(state.lastMonitorCheckAt))} — ${state.lastMonitorResultMessage}"
            } else {
                state.lastMonitorResultMessage
            }

            Text(
                text = lastCheckText,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                fontSize = 13.sp
            )

            // Compact inline readiness toggles (Notifications + Battery + Exact Alarms) so Home stays clean & scannable
            val needsBattery = state.hasSecureSettingsPermission && !state.isBatteryOptimizationIgnored
            val needsExactAlarms = state.hasSecureSettingsPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !state.canScheduleExactAlarms
            val needsNotifications = !state.areNotificationsEnabled

            if (needsNotifications || needsBattery || needsExactAlarms) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = DarkBorder.copy(alpha = 0.6f))
                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (needsNotifications) {
                        ReadinessRow(
                            icon = Icons.Default.NotificationsOff,
                            label = "Alerts & Guard-Down Notifications",
                            statusText = "Enable",
                            accentColor = GuardRed,
                            onClick = { OemReliabilityHelper.openNotificationSettings(context) }
                        )
                    }

                    if (needsBattery) {
                        ReadinessRow(
                            icon = Icons.Default.BatteryAlert,
                            label = "Unrestricted Battery",
                            statusText = "Fix",
                            accentColor = GuardAmber,
                            onClick = {
                                try {
                                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                    context.startActivity(intent)
                                } catch (_: Throwable) {
                                    try {
                                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                    } catch (_: Throwable) {
                                    }
                                }
                            }
                        )
                    }

                    if (needsExactAlarms) {
                        ReadinessRow(
                            icon = Icons.Default.Alarm,
                            label = "Exact 1-Min Doze Alarms",
                            statusText = "Allow",
                            accentColor = GuardAmber,
                            onClick = {
                                try {
                                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                    context.startActivity(intent)
                                } catch (_: Throwable) {
                                }
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCheckNow,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    border = BorderStroke(1.dp, DarkBorder),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Check & Fix Now", fontSize = 13.sp, maxLines = 1)
                }

                if (state.isGuardEnabled && !state.isMonitorServiceRunning) {
                    Button(
                        onClick = onRestartMonitor,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardAmber),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Restart",
                            color = OnAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Active Private DNS Summary Card
        SectionLabel("Private DNS Policy")
        SectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Dns,
                        contentDescription = null,
                        tint = GuardGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Android DNS Status",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }

                if (state.isGuardingMatch) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Matched",
                        tint = GuardGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val activeDesc = if (state.activeMode == DnsMode.HOSTNAME) {
                state.activeSpecifier.ifBlank { "(No Hostname Set)" }
            } else {
                state.activeMode.displayName
            }
            val targetDesc = if (state.targetMode == DnsMode.HOSTNAME) {
                state.targetSpecifier
            } else {
                state.targetMode.displayName
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(DarkSurfaceElevated)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("System Active", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text(
                        text = activeDesc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardGreen,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                HorizontalDivider(color = DarkBorder.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Locked Target", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text(
                        text = targetDesc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onAdoptCurrentSystemDns,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceElevated),
                    border = BorderStroke(1.dp, DarkBorder),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "Lock Current",
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = onNavigateToConfig,
                    modifier = Modifier.height(44.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = GuardGreen),
                    border = BorderStroke(1.dp, GuardGreen.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Configure", fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }

    if (showPinDialogForToggleOff) {
        PinAuthDialog(
            title = "Confirm Disarm",
            subtitle = "Enter PIN to turn off Private DNS Guard protection",
            securityManager = securityManager,
            onSuccess = {
                showPinDialogForToggleOff = false
                onToggleGuard(false)
            },
            onDismiss = { showPinDialogForToggleOff = false }
        )
    }

    if (showPinDialogForSnooze) {
        PinAuthDialog(
            title = "Confirm Pause",
            subtitle = "Enter PIN to temporarily pause Private DNS Guard",
            securityManager = securityManager,
            onSuccess = {
                showPinDialogForSnooze = false
                showSnoozeDialog = true
            },
            onDismiss = { showPinDialogForSnooze = false }
        )
    }

    if (showSnoozeDialog) {
        SnoozeDialog(
            onSnoozeSelected = { minutes ->
                showSnoozeDialog = false
                onSnoozeSelected(minutes)
            },
            onDismiss = { showSnoozeDialog = false }
        )
    }
}

@Composable
private fun MetricTileCard(
    icon: ImageVector,
    accentColor: Color,
    value: String,
    label: String,
    sublabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SectionCard(
        modifier = modifier,
        contentPadding = 16.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = sublabel,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ReadinessRow(
    icon: ImageVector,
    label: String,
    statusText: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accentColor.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "$statusText →",
            color = accentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

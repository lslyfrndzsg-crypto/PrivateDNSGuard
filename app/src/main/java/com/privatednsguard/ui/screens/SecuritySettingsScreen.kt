package com.privatednsguard.ui.screens

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.privatednsguard.R
import com.privatednsguard.data.model.DnsPolicyState
import com.privatednsguard.data.security.SecurityManager
import com.privatednsguard.receiver.DnsAdminReceiver
import com.privatednsguard.ui.components.GuardDimens
import com.privatednsguard.ui.components.GuardSwitch
import com.privatednsguard.ui.components.PinAuthDialog
import com.privatednsguard.ui.components.ScreenHeader
import com.privatednsguard.ui.components.SectionCard
import com.privatednsguard.ui.components.SectionLabel
import com.privatednsguard.ui.components.StatusPill
import com.privatednsguard.ui.theme.DarkBorder
import com.privatednsguard.ui.theme.DarkSurface
import com.privatednsguard.ui.theme.DarkSurfaceElevated
import com.privatednsguard.ui.theme.GuardAmber
import com.privatednsguard.ui.theme.GuardBlue
import com.privatednsguard.ui.theme.GuardGreen
import com.privatednsguard.ui.theme.GuardRed
import com.privatednsguard.ui.theme.OnAccent
import com.privatednsguard.ui.theme.TextMuted
import com.privatednsguard.ui.theme.TextPrimary
import com.privatednsguard.ui.theme.TextSecondary
import com.privatednsguard.util.OemReliabilityHelper

@Composable
fun SecuritySettingsScreen(
    state: DnsPolicyState,
    securityManager: SecurityManager,
    onNavigateToSetup: () -> Unit
) {
    val context = LocalContext.current

    var isPinSet by remember { mutableStateOf(securityManager.isPinSet()) }
    var isBiometricEnabled by remember { mutableStateOf(securityManager.isBiometricEnabled()) }
    var isAlertSoundEnabled by remember { mutableStateOf(securityManager.isAlertSoundEnabled()) }

    var showSetPinDialog by remember { mutableStateOf(false) }
    var showAuthToChangePin by remember { mutableStateOf(false) }
    var showAuthToRemovePin by remember { mutableStateOf(false) }
    var showAuthToDeactivateAdmin by remember { mutableStateOf(false) }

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
        ScreenHeader(
            title = "Security",
            subtitle = "App lock, anti-uninstall hardening, alerts, and background reliability."
        )

        SectionLabel("Access Control")

        // App Lock PIN Card
        SectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = GuardGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Master PIN Lock",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }

                StatusPill(
                    text = if (isPinSet) "Locked" else "Not Set",
                    color = if (isPinSet) GuardGreen else TextMuted
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Requires authentication to open PrivateDNS Guard, disarm DNS guard, or unblock apps.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (isPinSet) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { showAuthToChangePin = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceElevated),
                        border = BorderStroke(1.dp, DarkBorder),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Change PIN", color = TextPrimary, fontSize = 13.sp)
                    }

                    Button(
                        onClick = { showAuthToRemovePin = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceElevated),
                        border = BorderStroke(1.dp, GuardRed.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Remove PIN", color = GuardRed, fontSize = 13.sp)
                    }
                }

                // Biometric Option if supported
                if (securityManager.isBiometricSupported(context)) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val newBio = !isBiometricEnabled
                                isBiometricEnabled = newBio
                                securityManager.setBiometricEnabled(newBio)
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = null,
                                tint = if (isBiometricEnabled) GuardGreen else TextMuted
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Biometric Unlock",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Use fingerprint or face recognition",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                        GuardSwitch(
                            checked = isBiometricEnabled,
                            onCheckedChange = {
                                isBiometricEnabled = it
                                securityManager.setBiometricEnabled(it)
                            }
                        )
                    }
                }
            } else {
                Button(
                    onClick = { showSetPinDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(GuardDimens.ButtonHeight),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardGreen),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "Set Up 6-Digit Master PIN",
                        color = OnAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        SectionLabel("Device Hardening")

        // Device Admin (Optional Anti-Uninstall)
        SectionCard {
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
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = GuardBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Anti-Uninstall (Device Admin)",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }

                StatusPill(
                    text = if (state.isDeviceAdminActive) "Active" else "Optional",
                    color = if (state.isDeviceAdminActive) GuardGreen else TextMuted
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Prevents uninstalling PrivateDNS Guard unless deactivated here first.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = {
                    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    val component = ComponentName(context, DnsAdminReceiver::class.java)

                    if (state.isDeviceAdminActive) {
                        if (securityManager.isPinSet()) {
                            showAuthToDeactivateAdmin = true
                        } else {
                            dpm.removeActiveAdmin(component)
                            Toast.makeText(context, "Anti-Uninstall deactivated", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                            putExtra(
                                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                context.getString(R.string.device_admin_description)
                            )
                        }
                        context.startActivity(intent)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isDeviceAdminActive) DarkSurfaceElevated else GuardBlue
                ),
                border = if (state.isDeviceAdminActive) BorderStroke(1.dp, GuardRed.copy(alpha = 0.5f)) else null,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (state.isDeviceAdminActive) "Deactivate Anti-Uninstall" else "Activate Anti-Uninstall",
                    color = if (state.isDeviceAdminActive) GuardRed else OnAccent,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Notifications & Alerts Card
        SectionCard {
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
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = GuardGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Tamper & Guard-Down Sound",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = "Play sound & vibrate for alerts",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }

                GuardSwitch(
                    checked = isAlertSoundEnabled,
                    onCheckedChange = {
                        isAlertSoundEnabled = it
                        securityManager.setAlertSoundEnabled(it)
                    }
                )
            }
        }

        SectionLabel("24/7 Reliability & Permissions")

        // Background Reliability Card (Battery + Exact Alarms)
        SectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.BatteryAlert,
                        contentDescription = null,
                        tint = if (state.isBatteryOptimizationIgnored && state.canScheduleExactAlarms) GuardGreen else GuardAmber,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Background Reliability",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }

                StatusPill(
                    text = if (state.isBatteryOptimizationIgnored && state.canScheduleExactAlarms) "Optimal" else "Needs Setup",
                    color = if (state.isBatteryOptimizationIgnored && state.canScheduleExactAlarms) GuardGreen else GuardAmber
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Prevent Android Doze and OEM task killers from stopping the 1-minute monitor service.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = {
                    try {
                        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                        if (!powerManager.isIgnoringBatteryOptimizations(context.packageName)) {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        } else {
                            Toast.makeText(context, "Battery optimizations already unrestricted!", Toast.LENGTH_SHORT).show()
                        }
                    } catch (_: Throwable) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        } catch (_: Throwable) {
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceElevated),
                border = BorderStroke(1.dp, if (state.isBatteryOptimizationIgnored) GuardGreen.copy(alpha = 0.5f) else GuardAmber),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (state.isBatteryOptimizationIgnored) "Unrestricted Battery Active ✓" else "Exempt from Battery Saver",
                    color = if (state.isBatteryOptimizationIgnored) GuardGreen else TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        } catch (_: Throwable) {
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (state.canScheduleExactAlarms) GuardGreen else TextPrimary
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (state.canScheduleExactAlarms) GuardGreen.copy(alpha = 0.5f) else GuardAmber
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Alarm,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (state.canScheduleExactAlarms) "Exact 1-Min Alarms Allowed ✓" else "Allow Exact 1-Min Alarms",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Honor / MagicOS & OEM 24/7 Reliability Helper Card
        val isHonorHuawei = remember { OemReliabilityHelper.isHonorOrHuaweiDevice() }
        SectionCard(
            borderColor = if (isHonorHuawei) GuardBlue.copy(alpha = 0.6f) else DarkBorder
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
                        imageVector = Icons.Default.PhoneAndroid,
                        contentDescription = null,
                        tint = GuardBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isHonorHuawei) "Honor / MagicOS 24/7 Setup" else "OEM Auto-Launch & Overlay",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }

                if (isHonorHuawei) {
                    StatusPill(text = "Detected", color = GuardBlue, showDot = false)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (isHonorHuawei) {
                    "Honor MagicOS requires manual App Launch (Auto-launch, Secondary launch & Run in background), Lock in Recents (🔒), and Display Over Other Apps for 24/7 guard & App Blocker stability."
                } else {
                    "Configure OEM Auto-launch, Display Over Other Apps (for App Blocked screen), and disable 'Pause app activity if unused'."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = { OemReliabilityHelper.openOemAppLaunchSettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GuardBlue),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (isHonorHuawei) "Open Honor App Launch Manager" else "Open OEM Auto-Launch Settings",
                    color = OnAccent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { OemReliabilityHelper.openOverlaySettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (state.canDrawOverlays) GuardGreen else TextPrimary
                ),
                border = BorderStroke(
                    1.dp,
                    if (state.canDrawOverlays) GuardGreen.copy(alpha = 0.5f) else DarkBorder
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (state.canDrawOverlays) "Display Over Other Apps Allowed ✓" else "Allow Display Over Other Apps",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { OemReliabilityHelper.openAppDetailsSettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                border = BorderStroke(1.dp, DarkBorder),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "App Info (Restricted Settings & Unused Pause)",
                    fontSize = 13.sp
                )
            }

            if (!state.areNotificationsEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { OemReliabilityHelper.openNotificationSettings(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardRed),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "Enable Guard-Down Notifications",
                        color = com.privatednsguard.ui.theme.OnDanger,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Permissions Wizard Card
        SectionCard(onClick = onNavigateToSetup) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = GuardBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Permission Setup (Shizuku / ADB)",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (state.hasSecureSettingsPermission) "Granted & Active" else "Setup required",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.hasSecureSettingsPermission) GuardGreen else GuardBlue
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = TextSecondary
                )
            }
        }
    }

    if (showSetPinDialog) {
        CreatePinDialog(
            onPinCreated = { newPin ->
                securityManager.setPin(newPin)
                isPinSet = true
                showSetPinDialog = false
                Toast.makeText(context, "Master PIN successfully set!", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showSetPinDialog = false }
        )
    }

    if (showAuthToChangePin) {
        PinAuthDialog(
            title = "Verify Current PIN",
            subtitle = "Enter your current PIN to set a new one",
            securityManager = securityManager,
            onSuccess = {
                showAuthToChangePin = false
                showSetPinDialog = true
            },
            onDismiss = { showAuthToChangePin = false }
        )
    }

    if (showAuthToRemovePin) {
        PinAuthDialog(
            title = "Verify PIN Removal",
            subtitle = "Enter current PIN to remove app lock",
            securityManager = securityManager,
            onSuccess = {
                securityManager.removePin()
                isPinSet = false
                isBiometricEnabled = false
                showAuthToRemovePin = false
                Toast.makeText(context, "PIN removed", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showAuthToRemovePin = false }
        )
    }

    if (showAuthToDeactivateAdmin) {
        PinAuthDialog(
            title = "Deactivate Anti-Uninstall",
            subtitle = "Enter PIN to disable Device Administrator protection",
            securityManager = securityManager,
            onSuccess = {
                showAuthToDeactivateAdmin = false
                try {
                    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    val component = ComponentName(context, DnsAdminReceiver::class.java)
                    dpm.removeActiveAdmin(component)
                    Toast.makeText(context, "Anti-Uninstall deactivated", Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
            },
            onDismiss = { showAuthToDeactivateAdmin = false }
        )
    }
}

@Composable
fun CreatePinDialog(
    onPinCreated: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface),
            border = BorderStroke(1.dp, DarkBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
            ) {
                Text(
                    text = "Create Master PIN",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Enter a 6-digit numeric PIN to protect settings and blocked apps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = pin,
                    onValueChange = {
                        if (it.length <= 6 && it.all { c -> c.isDigit() }) {
                            pin = it
                            error = null
                        }
                    },
                    label = { Text("6-digit PIN") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = DarkSurfaceElevated,
                        unfocusedContainerColor = DarkSurfaceElevated,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedIndicatorColor = GuardGreen,
                        unfocusedIndicatorColor = DarkBorder
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = {
                        if (it.length <= 6 && it.all { c -> c.isDigit() }) {
                            confirmPin = it
                            error = null
                        }
                    },
                    label = { Text("Confirm PIN") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = DarkSurfaceElevated,
                        unfocusedContainerColor = DarkSurfaceElevated,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedIndicatorColor = GuardGreen,
                        unfocusedIndicatorColor = DarkBorder
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                if (error != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = error ?: "", color = GuardRed, style = MaterialTheme.typography.labelSmall)
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (pin.length != 6) {
                                error = "PIN must be exactly 6 digits."
                            } else if (pin != confirmPin) {
                                error = "PINs do not match."
                            } else {
                                onPinCreated(pin)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GuardGreen),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save PIN", color = OnAccent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

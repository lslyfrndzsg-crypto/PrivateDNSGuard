package com.privatednsguard.ui.screens

import android.widget.Toast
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.privatednsguard.data.model.DnsMode
import com.privatednsguard.data.model.DnsPolicyState
import com.privatednsguard.data.model.DnsProviderPreset
import com.privatednsguard.data.model.DnsValidation
import com.privatednsguard.data.model.ValidationResult
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.data.security.SecurityManager
import com.privatednsguard.service.PrivateDnsWatchdogService
import com.privatednsguard.ui.components.ActionBannerCard
import com.privatednsguard.ui.components.GuardDimens
import com.privatednsguard.ui.components.PinAuthDialog
import com.privatednsguard.ui.components.ScreenHeader
import com.privatednsguard.ui.components.SectionCard
import com.privatednsguard.ui.components.SectionLabel
import com.privatednsguard.ui.theme.DarkBorder
import com.privatednsguard.ui.theme.DarkSurfaceElevated
import com.privatednsguard.ui.theme.GuardGreen
import com.privatednsguard.ui.theme.GuardRed
import com.privatednsguard.ui.theme.OnAccent
import com.privatednsguard.ui.theme.TextPrimary
import com.privatednsguard.ui.theme.TextSecondary
import kotlinx.coroutines.launch

@Composable
fun DnsConfigScreen(
    state: DnsPolicyState,
    repository: DnsGuardRepository,
    securityManager: SecurityManager
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var selectedMode by remember(state.targetMode) { mutableStateOf(state.targetMode) }
    var hostnameInput by remember(state.targetSpecifier) { mutableStateOf(state.targetSpecifier) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var pendingModeChange by remember { mutableStateOf<Pair<DnsMode, String>?>(null) }

    fun requestPolicyChange(newMode: DnsMode, newSpecifier: String) {
        val isWeakeningPolicy = state.isGuardEnabled &&
                newMode != DnsMode.HOSTNAME &&
                selectedMode == DnsMode.HOSTNAME
        if (isWeakeningPolicy && securityManager.isPinSet()) {
            pendingModeChange = newMode to newSpecifier
        } else {
            selectedMode = newMode
            hostnameInput = newSpecifier
            repository.setTargetPolicy(newMode, newSpecifier)
            PrivateDnsWatchdogService.update(context)
        }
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
        ScreenHeader(
            title = "DNS Policy",
            subtitle = "Choose the exact Private DNS profile enforced every minute."
        )

        // Sync from System DNS Banner
        ActionBannerCard(
            icon = Icons.Default.Sync,
            accentColor = GuardGreen,
            title = "Sync From Current Android DNS",
            description = "Adopt whatever Private DNS is currently active in Android Settings.",
            onClick = {
                val activeMode = repository.readActiveSystemMode()
                val activeSpec = repository.readActiveSystemSpecifier()
                requestPolicyChange(activeMode, activeSpec)
                if (!(state.isGuardEnabled && activeMode != DnsMode.HOSTNAME && selectedMode == DnsMode.HOSTNAME && securityManager.isPinSet())) {
                    Toast
                        .makeText(context, "Synced active Android DNS into guard policy!", Toast.LENGTH_SHORT)
                        .show()
                }
            }
        )

        SectionLabel("Enforcement Mode")

        // Mode Selection Card
        SectionCard {
            Text(
                text = "Enforced Private DNS Mode",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            DnsMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { requestPolicyChange(mode, hostnameInput) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = (selectedMode == mode),
                        onClick = { requestPolicyChange(mode, hostnameInput) },
                        colors = RadioButtonDefaults.colors(
                            selectedColor = GuardGreen,
                            unselectedColor = TextSecondary
                        )
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = mode.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.Medium
                        )
                        val desc = when (mode) {
                            DnsMode.HOSTNAME -> "Always forces DNS-over-TLS through your designated provider."
                            DnsMode.OPPORTUNISTIC -> "Opportunistic DoT with network provider fallback."
                            DnsMode.OFF -> "Disables Private DNS."
                        }
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        if (selectedMode == DnsMode.HOSTNAME) {
            SectionLabel("Target Hostname")

            // Custom Hostname Editor
            SectionCard {
                Text(
                    text = "Target Hostname (DoT)",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Enter your custom NextDNS endpoint (e.g. xyz123.dns.nextdns.io) or pick a preset below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    fontSize = 13.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = hostnameInput,
                    onValueChange = { newVal ->
                        hostnameInput = newVal.trim()
                        val validation = DnsValidation.validateDoTHostname(newVal)
                        validationError = when (validation) {
                            is ValidationResult.Valid -> {
                                repository.setTargetPolicy(selectedMode, newVal)
                                null
                            }
                            is ValidationResult.Invalid -> validation.reason
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = validationError != null,
                    placeholder = { Text("e.g. dns.nextdns.io", color = TextSecondary) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = DarkSurfaceElevated,
                        unfocusedContainerColor = DarkSurfaceElevated,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedIndicatorColor = GuardGreen,
                        unfocusedIndicatorColor = DarkBorder,
                        errorIndicatorColor = GuardRed
                    ),
                    shape = RoundedCornerShape(GuardDimens.InnerCorner)
                )

                if (validationError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = validationError ?: "",
                        color = GuardRed,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = {
                        val validation = DnsValidation.validateDoTHostname(hostnameInput)
                        if (validation is ValidationResult.Invalid) {
                            validationError = validation.reason
                            return@Button
                        }
                        repository.setTargetPolicy(selectedMode, hostnameInput)
                        coroutineScope.launch {
                            val result = repository.applyTargetDnsToSystem()
                            PrivateDnsWatchdogService.update(context)
                            if (result.isSuccess) {
                                Toast.makeText(context, "Target applied to Android Settings!", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Error: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(GuardDimens.ButtonHeight),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardGreen),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Save & Apply to Android",
                        color = OnAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            SectionLabel("Reputable DNS Presets")

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DnsProviderPreset.PRESETS.forEach { preset ->
                    val isSelected = hostnameInput.equals(preset.hostname, ignoreCase = true)
                    SectionCard(
                        borderColor = if (isSelected) GuardGreen else DarkBorder,
                        borderWidth = if (isSelected) 1.5.dp else 1.dp,
                        contentPadding = 16.dp,
                        onClick = {
                            hostnameInput = preset.hostname
                            repository.setTargetPolicy(DnsMode.HOSTNAME, preset.hostname)
                            PrivateDnsWatchdogService.update(context)
                            validationError = null
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Dns,
                                        contentDescription = null,
                                        tint = GuardGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 16.sp
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = preset.hostname,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GuardGreen,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = preset.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }

                            if (isSelected) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = GuardGreen,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingChange = pendingModeChange
    if (pendingChange != null) {
        PinAuthDialog(
            title = "Confirm Policy Change",
            subtitle = "Enter PIN to change enforced Private DNS mode to ${pendingChange.first.displayName}",
            securityManager = securityManager,
            onSuccess = {
                selectedMode = pendingChange.first
                hostnameInput = pendingChange.second
                repository.setTargetPolicy(pendingChange.first, pendingChange.second)
                PrivateDnsWatchdogService.update(context)
                pendingModeChange = null
            },
            onDismiss = { pendingModeChange = null }
        )
    }
}

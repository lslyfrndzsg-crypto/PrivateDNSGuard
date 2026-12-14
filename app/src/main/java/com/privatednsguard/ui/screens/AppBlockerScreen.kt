package com.privatednsguard.ui.screens

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.privatednsguard.blocker.AppBlockerEngine
import com.privatednsguard.data.model.AppListFilter
import com.privatednsguard.data.model.InstalledAppInfo
import com.privatednsguard.data.repository.AppBlockerRepository
import com.privatednsguard.data.security.SecurityManager
import com.privatednsguard.ui.components.ActionBannerCard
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
import com.privatednsguard.ui.theme.GuardGreen
import com.privatednsguard.ui.theme.GuardRed
import com.privatednsguard.ui.theme.OnAccent
import com.privatednsguard.ui.theme.OnDanger
import com.privatednsguard.ui.theme.TextMuted
import com.privatednsguard.ui.theme.TextPrimary
import com.privatednsguard.ui.theme.TextSecondary
import kotlinx.coroutines.launch

private sealed class PendingPinAction {
    data object DisableBlocker : PendingPinAction()
    data class UnblockApp(val app: InstalledAppInfo) : PendingPinAction()
    data object ClearAllBlocks : PendingPinAction()
}

@Composable
fun AppBlockerScreen(
    repository: AppBlockerRepository,
    securityManager: SecurityManager
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val state by repository.blockerState.collectAsState()

    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(AppListFilter.ALL) }
    var pendingPinAction by remember { mutableStateOf<PendingPinAction?>(null) }

    fun reloadApps() {
        coroutineScope.launch {
            isLoadingApps = true
            repository.refreshState()
            installedApps = repository.loadInstalledApps()
            isLoadingApps = false
        }
    }

    LaunchedEffect(Unit) {
        reloadApps()
    }

    val installedSocialApps = remember(installedApps) {
        installedApps.filter { it.isSocialMedia }
    }
    val unblockedSocialApps = remember(installedSocialApps, state.blockedPackages) {
        installedSocialApps.filter { !state.blockedPackages.contains(it.packageName) }
    }

    val filteredApps = remember(installedApps, state.blockedPackages, searchQuery, selectedFilter) {
        AppBlockerEngine.filterAndSortApps(
            apps = installedApps,
            blockedPackages = state.blockedPackages,
            query = searchQuery,
            filter = selectedFilter
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        item(key = "header") {
            ScreenHeader(
                title = "App Blocker",
                subtitle = "Block social media or any installed app.",
                trailing = {
                    IconButton(onClick = { reloadApps() }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh installed apps",
                            tint = TextSecondary
                        )
                    }
                }
            )
        }

        // Accessibility Service Setup Banner
        item(key = "accessibility_banner") {
            AnimatedVisibility(visible = !state.isAccessibilityServiceEnabled) {
                ActionBannerCard(
                    icon = Icons.Default.AccessibilityNew,
                    accentColor = GuardAmber,
                    title = "Enable App Blocker Service",
                    description = "Tap to open Android Accessibility Settings and enable 'PrivateDNS Guard App Blocker'. Persists across reboots without Shizuku.",
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            Toast.makeText(
                                context,
                                "Enable 'PrivateDNS Guard App Blocker' in Installed Services",
                                Toast.LENGTH_LONG
                            ).show()
                        } catch (_: Throwable) {
                            Toast.makeText(context, "Unable to open Accessibility Settings", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }

        // Master App Blocker Control Card
        item(key = "master_card") {
            val isFullyActive = state.isBlockerEnabled && state.isAccessibilityServiceEnabled
            SectionCard(
                borderColor = when {
                    isFullyActive -> GuardGreen.copy(alpha = 0.6f)
                    state.isBlockerEnabled -> GuardAmber.copy(alpha = 0.6f)
                    else -> DarkBorder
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
                            imageVector = Icons.Default.Block,
                            contentDescription = null,
                            tint = when {
                                isFullyActive -> GuardGreen
                                state.isBlockerEnabled -> GuardAmber
                                else -> TextMuted
                            },
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "App Blocking Protection",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = when {
                                    isFullyActive -> "${state.blockedPackages.size} apps blocked • ${state.blockedLaunchCount} blocked launches"
                                    state.isBlockerEnabled -> "Waiting for Accessibility Service"
                                    else -> "App blocker is paused"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    isFullyActive -> GuardGreen
                                    state.isBlockerEnabled -> GuardAmber
                                    else -> TextMuted
                                }
                            )
                        }
                    }

                    GuardSwitch(
                        checked = state.isBlockerEnabled,
                        onCheckedChange = { willEnable ->
                            if (willEnable) {
                                repository.setBlockerEnabled(true)
                            } else if (securityManager.isPinSet()) {
                                pendingPinAction = PendingPinAction.DisableBlocker
                            } else {
                                repository.setBlockerEnabled(false)
                            }
                        }
                    )
                }

                if (state.blockedPackages.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            if (securityManager.isPinSet()) {
                                pendingPinAction = PendingPinAction.ClearAllBlocks
                            } else {
                                repository.clearAllBlockedApps()
                                Toast.makeText(context, "All apps unblocked", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                        border = BorderStroke(1.dp, DarkBorder),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Unblock All Apps (${state.blockedPackages.size})", fontSize = 13.sp)
                    }
                }
            }
        }

        // Quick Block Prominent Social Media Card
        if (installedSocialApps.isNotEmpty()) {
            item(key = "social_media_quick_card") {
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = null,
                                tint = GuardRed,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Prominent Social Media",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }

                        val blockedSocialCount = installedSocialApps.size - unblockedSocialApps.size
                        StatusPill(
                            text = "$blockedSocialCount/${installedSocialApps.size}",
                            color = if (unblockedSocialApps.isEmpty()) GuardGreen else GuardRed,
                            showDot = false
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "One-tap block for all prominent social apps installed on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        fontSize = 13.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    if (unblockedSocialApps.isNotEmpty()) {
                        Button(
                            onClick = {
                                repository.blockMultipleApps(unblockedSocialApps.map { it.packageName })
                                Toast.makeText(
                                    context,
                                    "Blocked ${unblockedSocialApps.size} social media apps!",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardRed),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Block All Social Media (${unblockedSocialApps.size})",
                                color = OnDanger,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = GuardGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "All detected social media apps are blocked",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GuardGreen,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        item(key = "apps_section_label") {
            SectionLabel("Installed Applications")
        }

        // Search & Filter Bar
        item(key = "search_filters") {
            Column {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search installed apps...", color = TextSecondary) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = TextSecondary
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = TextSecondary
                                )
                            }
                        }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = DarkSurfaceElevated,
                        unfocusedContainerColor = DarkSurfaceElevated,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedIndicatorColor = GuardGreen,
                        unfocusedIndicatorColor = DarkBorder
                    ),
                    shape = RoundedCornerShape(GuardDimens.InnerCorner)
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppListFilter.entries.forEach { filter ->
                        val shortLabel = when (filter) {
                            AppListFilter.ALL -> "All"
                            AppListFilter.SOCIAL -> "Social"
                            AppListFilter.BLOCKED -> "Blocked"
                        }
                        val count = when (filter) {
                            AppListFilter.ALL -> installedApps.size
                            AppListFilter.SOCIAL -> installedSocialApps.size
                            AppListFilter.BLOCKED -> installedApps.count { state.blockedPackages.contains(it.packageName) }
                        }
                        val selected = selectedFilter == filter
                        FilterChip(
                            selected = selected,
                            onClick = { selectedFilter = filter },
                            label = {
                                Text(
                                    text = "$shortLabel ($count)",
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = DarkSurface,
                                labelColor = TextSecondary,
                                selectedContainerColor = GuardGreen,
                                selectedLabelColor = OnAccent
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = DarkBorder,
                                selectedBorderColor = GuardGreen
                            )
                        )
                    }
                }
            }
        }

        // Loading / Empty / Installed App List
        if (isLoadingApps) {
            item(key = "loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = GuardGreen)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Loading installed apps...", color = TextSecondary)
                    }
                }
            }
        } else if (filteredApps.isEmpty()) {
            item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "No apps match \"$searchQuery\"."
                            selectedFilter == AppListFilter.BLOCKED -> "No apps blocked yet. Toggle any app below to block it."
                            selectedFilter == AppListFilter.SOCIAL -> "No prominent social media apps detected on this device."
                            else -> "No launchable apps found."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted
                    )
                }
            }
        } else {
            items(filteredApps, key = { it.packageName }) { app ->
                val isBlocked = state.blockedPackages.contains(app.packageName)
                InstalledAppRow(
                    app = app,
                    isBlocked = isBlocked,
                    onToggleBlock = { shouldBlock ->
                        if (shouldBlock) {
                            repository.blockApp(app.packageName)
                        } else if (securityManager.isPinSet()) {
                            pendingPinAction = PendingPinAction.UnblockApp(app)
                        } else {
                            repository.unblockApp(app.packageName)
                        }
                    }
                )
            }
        }
    }

    // Master PIN Verification Dialog for unblocking / disabling
    val activePinAction = pendingPinAction
    if (activePinAction != null) {
        val (title, subtitle) = when (activePinAction) {
            is PendingPinAction.DisableBlocker ->
                "Disable App Blocker" to "Enter PIN to pause app blocking protection"
            is PendingPinAction.UnblockApp ->
                "Unblock ${activePinAction.app.appName}" to "Enter PIN to allow launching ${activePinAction.app.appName}"
            is PendingPinAction.ClearAllBlocks ->
                "Unblock All Apps" to "Enter PIN to remove all apps from the block list"
        }

        PinAuthDialog(
            title = title,
            subtitle = subtitle,
            securityManager = securityManager,
            onSuccess = {
                when (activePinAction) {
                    is PendingPinAction.DisableBlocker -> repository.setBlockerEnabled(false)
                    is PendingPinAction.UnblockApp -> repository.unblockApp(activePinAction.app.packageName)
                    is PendingPinAction.ClearAllBlocks -> {
                        repository.clearAllBlockedApps()
                        Toast.makeText(context, "All apps unblocked", Toast.LENGTH_SHORT).show()
                    }
                }
                pendingPinAction = null
            },
            onDismiss = { pendingPinAction = null }
        )
    }
}

@Composable
private fun InstalledAppRow(
    app: InstalledAppInfo,
    isBlocked: Boolean,
    onToggleBlock: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val appIcon: ImageBitmap? = remember(app.packageName) {
        try {
            val drawable = context.packageManager.getApplicationIcon(app.packageName)
            drawable.toBitmap(width = 96, height = 96).asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleBlock(!isBlocked) },
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        border = BorderStroke(
            1.dp,
            if (isBlocked) GuardRed.copy(alpha = 0.6f) else DarkBorder
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (appIcon != null) {
                Image(
                    bitmap = appIcon,
                    contentDescription = app.appName,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DarkSurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Apps,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSocialMedia) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(GuardRed.copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Social",
                                color = GuardRed,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            GuardSwitch(
                checked = isBlocked,
                onCheckedChange = onToggleBlock,
                activeColor = GuardRed
            )
        }
    }
}

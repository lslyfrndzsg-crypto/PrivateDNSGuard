package com.privatednsguard.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOn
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
import com.privatednsguard.shizuku.ShizukuManager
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
import com.privatednsguard.ui.theme.GuardBlue
import com.privatednsguard.ui.theme.GuardGreen
import com.privatednsguard.ui.theme.GuardRed
import com.privatednsguard.ui.theme.OnAccent
import com.privatednsguard.ui.theme.OnDanger
import com.privatednsguard.ui.theme.TextMuted
import com.privatednsguard.ui.theme.TextPrimary
import com.privatednsguard.ui.theme.TextSecondary
import kotlinx.coroutines.launch

private sealed class PendingPinAction {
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
    val shizukuRunningFlow by ShizukuManager.isBinderReceived.collectAsState()
    val shizukuPermFlow by ShizukuManager.hasPermission.collectAsState()

    val isShizukuRunning = state.isShizukuRunning || shizukuRunningFlow || ShizukuManager.isShizukuRunning()
    val isShizukuAuthorized = state.isShizukuAuthorized || shizukuPermFlow || ShizukuManager.hasShizukuPermission()
    val isShizukuReady = isShizukuRunning && isShizukuAuthorized

    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var isApplyingChange by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(AppListFilter.ALL) }
    var pendingPinAction by remember { mutableStateOf<PendingPinAction?>(null) }

    fun reloadApps() {
        coroutineScope.launch {
            isLoadingApps = true
            ShizukuManager.checkAndUpdate()
            repository.refreshState()
            installedApps = repository.loadInstalledApps()
            isLoadingApps = false
        }
    }

    fun executeBlock(app: InstalledAppInfo) {
        if (!isShizukuReady) {
            Toast.makeText(context, "Start & authorize Shizuku first to suspend apps.", Toast.LENGTH_SHORT).show()
            return
        }
        coroutineScope.launch {
            isApplyingChange = true
            val result = repository.blockApp(app.packageName)
            isApplyingChange = false
            if (result.isSuccess) {
                Toast.makeText(context, "${app.appName} suspended by Android OS", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, result.exceptionOrNull()?.message ?: "Failed to block ${app.appName}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun executeUnblock(app: InstalledAppInfo) {
        if (!isShizukuReady) {
            Toast.makeText(context, "Start & authorize Shizuku first to unblock apps.", Toast.LENGTH_SHORT).show()
            return
        }
        coroutineScope.launch {
            isApplyingChange = true
            val result = repository.unblockApp(app.packageName)
            isApplyingChange = false
            if (result.isSuccess) {
                Toast.makeText(context, "${app.appName} unblocked", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, result.exceptionOrNull()?.message ?: "Failed to unblock ${app.appName}", Toast.LENGTH_LONG).show()
            }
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
        contentPadding = PaddingValues(
            horizontal = GuardDimens.ScreenHorizontalPadding,
            vertical = GuardDimens.ScreenVerticalPadding
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        item(key = "header") {
            ScreenHeader(
                title = "App Blocker",
                subtitle = "OS-level app suspend via Shizuku — zero Accessibility permission.",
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

        // Shizuku Readiness Banner (only shown when Shizuku isn't ready to make changes)
        item(key = "shizuku_banner") {
            AnimatedVisibility(visible = !isShizukuReady) {
                ActionBannerCard(
                    icon = Icons.Default.FlashOn,
                    accentColor = if (isShizukuRunning) GuardAmber else GuardBlue,
                    title = if (isShizukuRunning) "Authorize Shizuku" else "Start Shizuku to Edit Blocks",
                    description = if (isShizukuRunning) {
                        "Tap to allow PrivateDNS Guard to suspend/unsuspend apps via Shizuku."
                    } else {
                        "Already-blocked apps stay locked natively across reboots. Open Shizuku only when adding or removing blocks."
                    },
                    onClick = {
                        if (isShizukuRunning) {
                            ShizukuManager.requestShizukuPermission()
                        } else {
                            val launchIntent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            if (launchIntent != null) {
                                context.startActivity(launchIntent)
                            } else {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                                } catch (_: Throwable) {
                                    Toast.makeText(context, "Shizuku app is not installed.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                )
            }
        }

        // OS-Level App Blocker Summary Card
        item(key = "summary_card") {
            SectionCard(
                borderColor = when {
                    state.blockedPackages.isNotEmpty() -> GuardGreen.copy(alpha = 0.6f)
                    isShizukuReady -> DarkBorder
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
                            tint = if (state.blockedPackages.isNotEmpty()) GuardGreen else TextMuted,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "OS-Level App Suspend",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "${state.blockedPackages.size} app(s) suspended • 0% battery • Bank-app safe",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.blockedPackages.isNotEmpty()) GuardGreen else TextSecondary
                            )
                        }
                    }

                    StatusPill(
                        text = if (isShizukuReady) "Shizuku OK" else "Locked OS",
                        color = if (isShizukuReady) GuardGreen else GuardBlue
                    )
                }

                if (isApplyingChange) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = GuardGreen,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Applying OS suspension change...", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }

                if (state.blockedPackages.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            if (!isShizukuReady) {
                                Toast.makeText(context, "Start & authorize Shizuku first to unblock apps.", Toast.LENGTH_SHORT).show()
                            } else if (securityManager.isPinSet()) {
                                pendingPinAction = PendingPinAction.ClearAllBlocks
                            } else {
                                coroutineScope.launch {
                                    isApplyingChange = true
                                    val res = repository.clearAllBlockedApps()
                                    isApplyingChange = false
                                    if (res.isSuccess) {
                                        Toast.makeText(context, "All apps unblocked", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, res.exceptionOrNull()?.message ?: "Failed to unblock", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        enabled = !isApplyingChange,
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
                        text = "One-tap OS-level suspend for all prominent social apps installed on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        fontSize = 13.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    if (unblockedSocialApps.isNotEmpty()) {
                        Button(
                            onClick = {
                                if (!isShizukuReady) {
                                    Toast.makeText(context, "Start & authorize Shizuku first to block apps.", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                coroutineScope.launch {
                                    isApplyingChange = true
                                    val res = repository.blockMultipleApps(unblockedSocialApps.map { it.packageName })
                                    isApplyingChange = false
                                    if (res.isSuccess) {
                                        Toast.makeText(
                                            context,
                                            "Suspended ${res.getOrDefault(0)} social media apps!",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.exceptionOrNull()?.message ?: "Failed to suspend apps",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            },
                            enabled = !isApplyingChange,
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
                                text = "All detected social media apps are suspended",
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
                                    text = "${filter.label} ($count)",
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
                            selectedFilter == AppListFilter.BLOCKED -> "No apps suspended yet. Toggle any app below to block it."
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
                        if (isApplyingChange) return@InstalledAppRow
                        if (shouldBlock) {
                            executeBlock(app)
                        } else if (!isShizukuReady) {
                            Toast.makeText(context, "Start & authorize Shizuku first to unblock apps.", Toast.LENGTH_SHORT).show()
                        } else if (securityManager.isPinSet()) {
                            pendingPinAction = PendingPinAction.UnblockApp(app)
                        } else {
                            executeUnblock(app)
                        }
                    }
                )
            }
        }
    }

    // Master PIN Verification Dialog for unblocking
    val activePinAction = pendingPinAction
    if (activePinAction != null) {
        val (title, subtitle) = when (activePinAction) {
            is PendingPinAction.UnblockApp ->
                "Unblock ${activePinAction.app.appName}" to "Enter PIN to unsuspend ${activePinAction.app.appName}"
            is PendingPinAction.ClearAllBlocks ->
                "Unblock All Apps" to "Enter PIN to unsuspend all blocked apps"
        }

        PinAuthDialog(
            title = title,
            subtitle = subtitle,
            securityManager = securityManager,
            onSuccess = {
                when (activePinAction) {
                    is PendingPinAction.UnblockApp -> executeUnblock(activePinAction.app)
                    is PendingPinAction.ClearAllBlocks -> {
                        coroutineScope.launch {
                            isApplyingChange = true
                            val res = repository.clearAllBlockedApps()
                            isApplyingChange = false
                            if (res.isSuccess) {
                                Toast.makeText(context, "All apps unblocked", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, res.exceptionOrNull()?.message ?: "Failed to unblock", Toast.LENGTH_LONG).show()
                            }
                        }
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

package com.privatednsguard.blocker

import com.privatednsguard.data.model.AppListFilter
import com.privatednsguard.data.model.InstalledAppInfo

sealed class AppBlockerDecision {
    data object Allow : AppBlockerDecision()
    data class Block(val packageName: String) : AppBlockerDecision()
}

/**
 * Pure, deterministic validation, safety, and filtering logic for the OS-level App Blocker.
 * Guarantees critical OS packages (SystemUI, dialer, emergency, Shizuku) and PrivateDNS Guard itself
 * can never be suspended.
 */
object AppBlockerEngine {

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")

    val PROTECTED_SYSTEM_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.hihonor.settings",
        "com.huawei.settings",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.emergency",
        "com.android.server.telecom",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "moe.shizuku.privileged.api"
    )

    fun isValidPackageName(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return PACKAGE_NAME_REGEX.matches(packageName) && packageName.contains('.')
    }

    fun isProtectedSystemPackage(packageName: String, ownPackageName: String): Boolean {
        return packageName == ownPackageName || PROTECTED_SYSTEM_PACKAGES.contains(packageName)
    }

    fun evaluate(
        foregroundPackage: String?,
        ownPackageName: String,
        isBlockerEnabled: Boolean,
        blockedPackages: Set<String>
    ): AppBlockerDecision {
        if (!isBlockerEnabled) return AppBlockerDecision.Allow
        val pkg = foregroundPackage?.trim().orEmpty()
        if (pkg.isEmpty()) return AppBlockerDecision.Allow
        if (isProtectedSystemPackage(pkg, ownPackageName)) return AppBlockerDecision.Allow

        return if (blockedPackages.contains(pkg)) {
            AppBlockerDecision.Block(pkg)
        } else {
            AppBlockerDecision.Allow
        }
    }

    fun filterAndSortApps(
        apps: List<InstalledAppInfo>,
        blockedPackages: Set<String>,
        query: String,
        filter: AppListFilter
    ): List<InstalledAppInfo> {
        val trimmedQuery = query.trim().lowercase()

        return apps
            .asSequence()
            .filter { app ->
                when (filter) {
                    AppListFilter.ALL -> true
                    AppListFilter.SOCIAL -> app.isSocialMedia
                    AppListFilter.BLOCKED -> blockedPackages.contains(app.packageName)
                }
            }
            .filter { app ->
                if (trimmedQuery.isEmpty()) {
                    true
                } else {
                    app.appName.lowercase().contains(trimmedQuery) ||
                            app.packageName.lowercase().contains(trimmedQuery)
                }
            }
            .sortedWith(
                compareByDescending<InstalledAppInfo> { blockedPackages.contains(it.packageName) }
                    .thenByDescending { it.isSocialMedia }
                    .thenBy { it.appName.lowercase() }
            )
            .toList()
    }
}

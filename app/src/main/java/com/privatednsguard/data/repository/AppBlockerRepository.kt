package com.privatednsguard.data.repository

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.privatednsguard.blocker.AppBlockerEngine
import com.privatednsguard.data.model.AppBlockerState
import com.privatednsguard.data.model.InstalledAppInfo
import com.privatednsguard.data.model.ProminentSocialApps
import com.privatednsguard.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Manages OS-level app blocking using Shizuku (`pm suspend` / `pm unsuspend`).
 *
 * Zero Accessibility Service and zero Overlay (`SYSTEM_ALERT_WINDOW`) permissions are used,
 * keeping banking and financial apps 100% compatible while ensuring blocked apps remain
 * natively suspended by Android across reboots and OEM task killers with 0% battery overhead.
 */
class AppBlockerRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _blockerState = MutableStateFlow(AppBlockerState())
    val blockerState: StateFlow<AppBlockerState> = _blockerState.asStateFlow()

    companion object {
        private const val PREFS_NAME = "app_blocker_policy"
        private const val KEY_BLOCKED_PACKAGES = "key_blocked_packages"

        @Volatile
        private var INSTANCE: AppBlockerRepository? = null

        fun getInstance(context: Context): AppBlockerRepository {
            return INSTANCE ?: synchronized(this) {
                val instance = AppBlockerRepository(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    init {
        refreshState()
    }

    fun refreshState() {
        val shizukuRunning = ShizukuManager.isShizukuRunning()
        val shizukuAuthorized = ShizukuManager.hasShizukuPermission()
        val savedBlocked = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet())?.toSet() ?: emptySet()

        _blockerState.update {
            it.copy(
                isShizukuRunning = shizukuRunning,
                isShizukuAuthorized = shizukuAuthorized,
                blockedPackages = savedBlocked
            )
        }
    }

    fun isPackageSuspendedBySystem(packageName: String): Boolean {
        return try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            (appInfo.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun blockApp(packageName: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!AppBlockerEngine.isValidPackageName(packageName) ||
            AppBlockerEngine.isProtectedSystemPackage(packageName, context.packageName)
        ) {
            return@withContext Result.failure(IllegalArgumentException("This system app cannot be blocked."))
        }

        val res = ShizukuManager.suspendPackages(listOf(packageName))
        if (res.isFailure) {
            refreshState()
            return@withContext Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to block app."))
        }

        // Verify Android OS actually suspended the package (pm suspend can exit 0 even when refusing a protected app)
        if (!isPackageSuspendedBySystem(packageName)) {
            refreshState()
            return@withContext Result.failure(IllegalStateException("Android did not suspend this app (it may be protected by the OS)."))
        }

        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        current.add(packageName)
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, current).commit()
        refreshState()
        Result.success(Unit)
    }

    suspend fun unblockApp(packageName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val res = ShizukuManager.unsuspendPackages(listOf(packageName))
        if (res.isFailure) {
            refreshState()
            return@withContext Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to unblock app."))
        }

        if (isPackageSuspendedBySystem(packageName)) {
            refreshState()
            return@withContext Result.failure(IllegalStateException("App is still suspended by Android (check Digital Wellbeing / Parental Controls)."))
        }

        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        current.remove(packageName)
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, current).commit()
        refreshState()
        Result.success(Unit)
    }

    suspend fun blockMultipleApps(packages: Collection<String>): Result<Int> = withContext(Dispatchers.IO) {
        val allowed = packages.filter {
            AppBlockerEngine.isValidPackageName(it) &&
                    !AppBlockerEngine.isProtectedSystemPackage(it, context.packageName)
        }.distinct()

        if (allowed.isEmpty()) return@withContext Result.success(0)

        val res = ShizukuManager.suspendPackages(allowed)
        if (res.isFailure) {
            refreshState()
            return@withContext res
        }

        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        var newlySuspended = 0
        for (pkg in allowed) {
            if (isPackageSuspendedBySystem(pkg)) {
                if (current.add(pkg)) {
                    newlySuspended++
                }
            }
        }
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, current).commit()
        refreshState()
        if (newlySuspended > 0) {
            Result.success(newlySuspended)
        } else {
            Result.failure(IllegalStateException("Android did not suspend the selected apps."))
        }
    }

    suspend fun clearAllBlockedApps(): Result<Unit> = withContext(Dispatchers.IO) {
        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        if (current.isEmpty()) {
            refreshState()
            return@withContext Result.success(Unit)
        }

        val res = ShizukuManager.unsuspendPackages(current)
        if (res.isFailure) {
            refreshState()
            return@withContext Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to unblock apps."))
        }

        // Keep only any package that somehow remained suspended
        val remaining = current.filter { isPackageSuspendedBySystem(it) }.toSet()
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, remaining).commit()
        refreshState()
        Result.success(Unit)
    }

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launcherPackages = getHomeLauncherPackages(pm)

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    mainIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            }
        } catch (_: Throwable) {
            emptyList()
        }

        val seen = HashSet<String>()
        val result = ArrayList<InstalledAppInfo>()
        val liveSuspended = HashSet<String>()

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (!seen.add(pkg)) continue
            if (AppBlockerEngine.isProtectedSystemPackage(pkg, context.packageName)) continue
            if (launcherPackages.contains(pkg)) continue

            val appInfo = info.activityInfo?.applicationInfo
            val isSuspended = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
            if (isSuspended) {
                liveSuspended.add(pkg)
            }

            val label = try {
                info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            } catch (_: Throwable) {
                pkg
            }

            result.add(
                InstalledAppInfo(
                    packageName = pkg,
                    appName = label,
                    isSocialMedia = ProminentSocialApps.isSocialMedia(pkg),
                    isSystemSuspended = isSuspended
                )
            )
        }

        // Sync saved set with live OS suspension state only when PackageManager returned valid results
        if (resolveInfos.isNotEmpty()) {
            prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, liveSuspended).apply()
            refreshState()
        }

        result.sortedBy { it.appName.lowercase() }
    }

    private fun getHomeLauncherPackages(pm: PackageManager): Set<String> {
        return try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
            }
            val homes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(homeIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(homeIntent, 0)
            }
            homes.mapNotNull { it.activityInfo?.packageName }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
    }
}

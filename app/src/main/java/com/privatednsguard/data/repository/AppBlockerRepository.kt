package com.privatednsguard.data.repository

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import com.privatednsguard.blocker.AppBlockerEngine
import com.privatednsguard.data.model.AppBlockerState
import com.privatednsguard.data.model.InstalledAppInfo
import com.privatednsguard.data.model.ProminentSocialApps
import com.privatednsguard.service.AppBlockerAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

class AppBlockerRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _blockerState = MutableStateFlow(AppBlockerState())
    val blockerState: StateFlow<AppBlockerState> = _blockerState.asStateFlow()

    companion object {
        private const val PREFS_NAME = "app_blocker_policy"
        private const val KEY_BLOCKER_ENABLED = "key_blocker_enabled"
        private const val KEY_BLOCKED_PACKAGES = "key_blocked_packages"
        private const val KEY_BLOCKED_LAUNCH_COUNT = "key_blocked_launch_count"
        private const val KEY_LAST_BLOCKED_APP = "key_last_blocked_app"
        private const val KEY_LAST_BLOCKED_AT = "key_last_blocked_at"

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

    fun isAccessibilityServiceEnabled(): Boolean {
        if (AppBlockerAccessibilityService.isConnected) return true

        return try {
            val expectedComponent = ComponentName(context, AppBlockerAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val entry = splitter.next()
                val parsed = ComponentName.unflattenFromString(entry)
                if (parsed != null && parsed == expectedComponent) {
                    return true
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun refreshState() {
        val isEnabled = prefs.getBoolean(KEY_BLOCKER_ENABLED, false)
        val blocked = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet())?.toSet() ?: emptySet()
        val count = prefs.getInt(KEY_BLOCKED_LAUNCH_COUNT, 0)
        val lastApp = prefs.getString(KEY_LAST_BLOCKED_APP, null)
        val lastAt = prefs.getLong(KEY_LAST_BLOCKED_AT, 0L)
        val accessibilityEnabled = isAccessibilityServiceEnabled()

        _blockerState.update {
            it.copy(
                isBlockerEnabled = isEnabled,
                isAccessibilityServiceEnabled = accessibilityEnabled,
                blockedPackages = blocked,
                blockedLaunchCount = count,
                lastBlockedAppName = lastApp,
                lastBlockedAt = lastAt
            )
        }
    }

    fun setBlockerEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BLOCKER_ENABLED, enabled).commit()
        if (!enabled) {
            com.privatednsguard.monitor.DnsMonitorNotificationHelper.cancelAppBlockerDownNotification(context)
        }
        refreshState()
    }

    fun blockApp(packageName: String) {
        if (AppBlockerEngine.isProtectedSystemPackage(packageName, context.packageName)) return
        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        val wasEmpty = current.isEmpty()
        current.add(packageName)

        val editor = prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, current)
        if (wasEmpty && !prefs.getBoolean(KEY_BLOCKER_ENABLED, false)) {
            editor.putBoolean(KEY_BLOCKER_ENABLED, true)
        }
        editor.commit()
        refreshState()
    }

    fun unblockApp(packageName: String) {
        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        current.remove(packageName)
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, current).commit()
        refreshState()
    }

    fun blockMultipleApps(packages: Collection<String>) {
        val current = HashSet(prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet())
        packages.forEach { pkg ->
            if (!AppBlockerEngine.isProtectedSystemPackage(pkg, context.packageName)) {
                current.add(pkg)
            }
        }
        val editor = prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, current)
        if (current.isNotEmpty() && !prefs.getBoolean(KEY_BLOCKER_ENABLED, false)) {
            editor.putBoolean(KEY_BLOCKER_ENABLED, true)
        }
        editor.commit()
        refreshState()
    }

    fun clearAllBlockedApps() {
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, emptySet()).commit()
        refreshState()
    }

    fun recordBlockedAttempt(appName: String) {
        val newCount = prefs.getInt(KEY_BLOCKED_LAUNCH_COUNT, 0) + 1
        prefs.edit()
            .putInt(KEY_BLOCKED_LAUNCH_COUNT, newCount)
            .putString(KEY_LAST_BLOCKED_APP, appName)
            .putLong(KEY_LAST_BLOCKED_AT, System.currentTimeMillis())
            .apply()
        refreshState()
    }

    fun resolveAppName(packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: packageName
        } catch (_: Throwable) {
            packageName
        }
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

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (!seen.add(pkg)) continue
            if (AppBlockerEngine.isProtectedSystemPackage(pkg, context.packageName)) continue
            if (launcherPackages.contains(pkg)) continue

            val label = try {
                info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            } catch (_: Throwable) {
                pkg
            }

            result.add(
                InstalledAppInfo(
                    packageName = pkg,
                    appName = label,
                    isSocialMedia = ProminentSocialApps.isSocialMedia(pkg)
                )
            )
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

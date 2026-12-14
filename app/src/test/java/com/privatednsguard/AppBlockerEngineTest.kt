package com.privatednsguard

import com.privatednsguard.blocker.AppBlockerDecision
import com.privatednsguard.blocker.AppBlockerEngine
import com.privatednsguard.data.model.AppListFilter
import com.privatednsguard.data.model.InstalledAppInfo
import com.privatednsguard.data.model.ProminentSocialApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppBlockerEngineTest {

    private val ownPkg = "com.privatednsguard"

    @Test
    fun blockedAppWhenEnabled_returnsBlockDecision() {
        val decision = AppBlockerEngine.evaluate(
            foregroundPackage = "com.instagram.android",
            ownPackageName = ownPkg,
            isBlockerEnabled = true,
            blockedPackages = setOf("com.instagram.android", "com.zhiliaoapp.musically")
        )
        assertEquals(AppBlockerDecision.Block("com.instagram.android"), decision)
    }

    @Test
    fun blockedAppWhenDisabled_returnsAllow() {
        val decision = AppBlockerEngine.evaluate(
            foregroundPackage = "com.instagram.android",
            ownPackageName = ownPkg,
            isBlockerEnabled = false,
            blockedPackages = setOf("com.instagram.android")
        )
        assertEquals(AppBlockerDecision.Allow, decision)
    }

    @Test
    fun ownAppAndProtectedSystemPackages_areNeverBlocked() {
        val blocked = setOf(
            ownPkg,
            "com.android.systemui",
            "com.android.settings",
            "com.android.dialer",
            "com.android.emergency",
            "moe.shizuku.privileged.api",
            "android"
        )

        for (pkg in blocked) {
            val decision = AppBlockerEngine.evaluate(
                foregroundPackage = pkg,
                ownPackageName = ownPkg,
                isBlockerEnabled = true,
                blockedPackages = blocked
            )
            assertEquals("Expected $pkg to never be blocked", AppBlockerDecision.Allow, decision)
        }
    }

    @Test
    fun packageNameValidation_rejectsShellInjectionAndMalformedNames() {
        assertTrue(AppBlockerEngine.isValidPackageName("com.instagram.android"))
        assertTrue(AppBlockerEngine.isValidPackageName("com.zhiliaoapp.musically"))
        assertFalse(AppBlockerEngine.isValidPackageName(null))
        assertFalse(AppBlockerEngine.isValidPackageName(""))
        assertFalse(AppBlockerEngine.isValidPackageName("nodot"))
        assertFalse(AppBlockerEngine.isValidPackageName("com.foo; rm -rf /"))
        assertFalse(AppBlockerEngine.isValidPackageName("com.foo && id"))
    }

    @Test
    fun nullOrBlankPackage_returnsAllow() {
        assertEquals(
            AppBlockerDecision.Allow,
            AppBlockerEngine.evaluate(null, ownPkg, true, setOf("com.instagram.android"))
        )
        assertEquals(
            AppBlockerDecision.Allow,
            AppBlockerEngine.evaluate("   ", ownPkg, true, setOf("com.instagram.android"))
        )
    }

    @Test
    fun prominentSocialMediaCatalog_identifiesMajorSocialApps() {
        assertTrue(ProminentSocialApps.isSocialMedia("com.instagram.android"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.zhiliaoapp.musically"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.facebook.katana"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.twitter.android"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.google.android.youtube"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.snapchat.android"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.reddit.frontpage"))
        assertTrue(ProminentSocialApps.isSocialMedia("com.instagram.barcelona"))
        assertFalse(ProminentSocialApps.isSocialMedia("com.android.calculator2"))
    }

    @Test
    fun filterAndSortApps_filtersByCategorySearchAndPrioritizesBlockedAndSocial() {
        val apps = listOf(
            InstalledAppInfo("com.example.notes", "Notes", isSocialMedia = false),
            InstalledAppInfo("com.instagram.android", "Instagram", isSocialMedia = true),
            InstalledAppInfo("com.example.calc", "Calculator", isSocialMedia = false),
            InstalledAppInfo("com.reddit.frontpage", "Reddit", isSocialMedia = true)
        )
        val blocked = setOf("com.example.notes")

        // All apps: blocked first, then social media, then alphabetical
        val allSorted = AppBlockerEngine.filterAndSortApps(apps, blocked, "", AppListFilter.ALL)
        assertEquals(
            listOf("com.example.notes", "com.instagram.android", "com.reddit.frontpage", "com.example.calc"),
            allSorted.map { it.packageName }
        )

        // Social filter
        val socialOnly = AppBlockerEngine.filterAndSortApps(apps, blocked, "", AppListFilter.SOCIAL)
        assertEquals(
            listOf("com.instagram.android", "com.reddit.frontpage"),
            socialOnly.map { it.packageName }
        )

        // Blocked filter
        val blockedOnly = AppBlockerEngine.filterAndSortApps(apps, blocked, "", AppListFilter.BLOCKED)
        assertEquals(listOf("com.example.notes"), blockedOnly.map { it.packageName })

        // Search by name or package
        val searchMatch = AppBlockerEngine.filterAndSortApps(apps, blocked, "frontpage", AppListFilter.ALL)
        assertEquals(listOf("com.reddit.frontpage"), searchMatch.map { it.packageName })
    }
}

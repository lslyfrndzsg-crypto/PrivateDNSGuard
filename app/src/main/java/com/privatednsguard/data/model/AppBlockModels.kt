package com.privatednsguard.data.model

/**
 * Curated catalog of prominent social media & high-distraction apps so users can
 * filter and block them in one tap, in addition to selecting any installed app.
 */
object ProminentSocialApps {

    val SOCIAL_MEDIA_PACKAGES: Set<String> = setOf(
        // Instagram & Threads
        "com.instagram.android",
        "com.instagram.lite",
        "com.instagram.barcelona",
        // TikTok
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.ss.android.ugc.aweme",
        "com.zhiliaoapp.musically.go",
        // Facebook & Messenger
        "com.facebook.katana",
        "com.facebook.lite",
        "com.facebook.orca",
        "com.facebook.mlite",
        // X (Twitter)
        "com.twitter.android",
        "com.twitter.android.lite",
        // YouTube
        "com.google.android.youtube",
        // Snapchat
        "com.snapchat.android",
        // Reddit
        "com.reddit.frontpage",
        // Discord
        "com.discord",
        // Messaging / Social
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "com.tencent.mm",
        // Other prominent social platforms
        "com.pinterest",
        "com.linkedin.android",
        "tv.twitch.android.app",
        "xyz.blueskyweb.app",
        "com.tumblr",
        "com.quora.android",
        "com.viber.voip",
        "jp.naver.line.android",
        "com.bereal.ft"
    )

    fun isSocialMedia(packageName: String): Boolean {
        return SOCIAL_MEDIA_PACKAGES.contains(packageName)
    }
}

enum class AppListFilter(val label: String) {
    ALL("All"),
    SOCIAL("Social"),
    BLOCKED("Blocked")
}

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val isSocialMedia: Boolean,
    val isSystemSuspended: Boolean = false
)

data class AppBlockerState(
    val isShizukuRunning: Boolean = false,
    val isShizukuAuthorized: Boolean = false,
    val blockedPackages: Set<String> = emptySet()
) {
    val isShizukuReady: Boolean
        get() = isShizukuRunning && isShizukuAuthorized
}

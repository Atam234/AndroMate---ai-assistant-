package com.tuc6.app.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** The installed apps by the names people call them ("YouTube", "fb", "play store"). */
object Apps {
    data class App(val label: String, val pkg: String)

    fun list(ctx: Context): List<App> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
    }

    private val NICKNAMES = mapOf(
        "fb" to "facebook", "messenger" to "messenger", "ig" to "instagram", "yt" to "youtube", "tiktok" to "tiktok",
        "play store" to "play store", "playstore" to "play store", "gmail" to "gmail", "maps" to "maps", "gcash" to "gcash",
        "settings" to "settings", "setting" to "settings", "kamera" to "camera", "orasan" to "clock", "kalkulator" to "calculator",
        "mensahe" to "messages", "telepono" to "phone", "litrato" to "gallery", "mga litrato" to "gallery",
    )

    /** The app the [name] means: same name, then starts with it, then contains it. */
    fun find(ctx: Context, name: String, apps: List<App> = list(ctx)): App? {
        val n = name.lowercase().trim().removeSuffix(" app").let { NICKNAMES[it] ?: it }
        if (n.isBlank()) return null
        return apps.firstOrNull { it.label.lowercase() == n || it.pkg == n }
            ?: apps.firstOrNull { it.label.lowercase().startsWith(n) }
            ?: apps.firstOrNull { it.label.lowercase().contains(n) || (n.length > 3 && n.contains(it.label.lowercase())) }
            ?: if (n == "gallery") apps.firstOrNull { it.label.lowercase().let { l -> l.contains("photos") || l.contains("gallery") } } else null
    }

    /** Apps that must never be force-stopped by a voice order. */
    fun protectedPkg(ctx: Context, pkg: String) =
        pkg == ctx.packageName || pkg == "android" || pkg.startsWith("com.android.systemui") || pkg == "com.android.phone" ||
            pkg == "moe.shizuku.privileged.api" || pkg.contains("launcher")
}

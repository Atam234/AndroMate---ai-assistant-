package com.tuc6.app.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.tuc6.core.hear.Hearing

/** The installed apps by the names people call them ("YouTube", "fb", "play store"). */
object Apps {
    data class App(val label: String, val pkg: String)

    fun list(ctx: Context): List<App> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
    }

    /**
     * The app the [name] means: same name, then starts with it, then contains it. Two or three letters
     * are only the start of a word when they are a whole word: "lo" is not Loklok.
     */
    fun find(ctx: Context, name: String, apps: List<App> = list(ctx)): App? {
        val n = name.lowercase().trim().removeSuffix(" app").let { Hearing.NICKNAMES[it] ?: it }
        if (n.isBlank()) return null
        return apps.firstOrNull { it.label.lowercase() == n || it.pkg == n }
            ?: apps.firstOrNull { val l = it.label.lowercase(); l.startsWith("$n ") || n.length > 3 && l.startsWith(n) }
            ?: apps.firstOrNull { val l = it.label.lowercase(); " $l ".contains(" $n ") || n.length > 3 && (l.contains(n) || l.length > 2 && " $n ".contains(" $l ")) }
            ?: if (n == "gallery") apps.firstOrNull { it.label.lowercase().let { l -> l.contains("photos") || l.contains("gallery") } } else null
    }

    /** Apps that must never be force-stopped by a voice order. */
    fun protectedPkg(ctx: Context, pkg: String) =
        pkg == ctx.packageName || pkg == "android" || pkg.startsWith("com.android.systemui") || pkg == "com.android.phone" ||
            pkg == "moe.shizuku.privileged.api" || pkg.contains("launcher")
}

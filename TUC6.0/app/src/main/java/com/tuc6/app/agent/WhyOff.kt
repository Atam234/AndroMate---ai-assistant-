package com.tuc6.app.agent

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.tuc6.app.tuc
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why TUC stopped the last time, from Android's own record of ended apps. Android turns an
 * accessibility service off when its app is force-stopped (many phones do that on "Clear all" in
 * Recents or to save battery) or keeps crashing, and says nothing about it; this does.
 */
object WhyOff {
    private const val RECENT_MS = 24 * 3600_000L

    /** One line with the time, or null when TUC did not stop in the last day (or stopped normally). */
    fun last(ctx: Context, now: Long = System.currentTimeMillis()): String? {
        val all = runCatching { ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, 5) }.getOrNull().orEmpty()
        val i = all.firstOrNull { it.processName == ctx.packageName && it.reason !in NORMAL } ?: return null
        if (now - i.timestamp > RECENT_MS) return null
        return SimpleDateFormat("h:mm a", Locale.US).format(Date(i.timestamp)) + ": " + explain(ctx, i)
    }

    private fun explain(ctx: Context, i: ApplicationExitInfo): String = when (i.reason) {
        ApplicationExitInfo.REASON_CRASH -> "TUC had an error and stopped. " + ctx.tuc.settings.lastCrash.substringAfter(": ").take(160)
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "a built-in part of TUC (sound or vision) crashed."
        ApplicationExitInfo.REASON_ANR -> "TUC stopped responding, so Android closed it."
        ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone ran out of memory and closed TUC."
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED ->
            "TUC was force-stopped: \"Clear all\" in Recents, the phone's cleaner, or \"Force stop\". Lock TUC in Recents so it stays."
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "the phone closed TUC to save battery. Turn off battery saving for TUC in Settings."
        else -> "the phone closed TUC to save battery or memory" + i.description?.takeIf { it.isNotBlank() }?.let { " (${it.take(80)})" }.orEmpty() + "."
    }

    /** An update, a changed permission or a normal end: nothing to report. */
    private val NORMAL = setOf(ApplicationExitInfo.REASON_EXIT_SELF, ApplicationExitInfo.REASON_PERMISSION_CHANGE, 15 /* package state */, 16 /* updated */)
}

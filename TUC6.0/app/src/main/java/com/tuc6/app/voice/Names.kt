package com.tuc6.app.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.ContactsContract
import com.tuc6.app.agent.Apps
import com.tuc6.core.hear.Hearing

/**
 * The names an order can hold on this phone, for matching what was heard by sound. The people come
 * from the contacts (when allowed) and are only compared here: they are never sent anywhere.
 */
object Names {
    @Volatile private var cached = Hearing.Names()
    @Volatile private var readAt = 0L

    /** The names as last read. */
    fun now(): Hearing.Names = cached

    /** Reads them again in the background when they are old. You speak for seconds; this takes a fraction of one. */
    fun warm(ctx: Context) {
        val t = SystemClock.elapsedRealtime()
        if (readAt != 0L && t - readAt < FRESH_MS) return
        readAt = t
        Thread { runCatching { cached = read(ctx.applicationContext) } }.start()
    }

    /** Reads them anew next time (an app was added, or another test starts). */
    @androidx.annotation.VisibleForTesting
    fun forget() { readAt = 0L }

    private fun read(ctx: Context) = Hearing.Names(Apps.list(ctx).map { it.label }.filter { it.isNotBlank() }.distinct(), people(ctx))

    private fun people(ctx: Context): List<String> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val name = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        val full = mutableSetOf<String>()
        ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(name), null, null, null)
            ?.use { c -> while (c.moveToNext() && full.size < MOST) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { full += it } }
        // "Tawagan si Jhun" means Jun Dela Cruz: each part of a name counts too.
        return (full + full.flatMap { it.split(Regex("[\\s.,()-]+")) }.filter { it.length >= 3 && it.first().isLetter() }).distinct()
    }

    private const val FRESH_MS = 5 * 60_000L
    private const val MOST = 2000
}

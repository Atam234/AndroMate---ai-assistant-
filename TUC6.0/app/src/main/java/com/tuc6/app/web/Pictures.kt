package com.tuc6.app.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import com.tuc6.app.tuc
import com.tuc6.app.util.Images
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.web.Pic
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pictures from the web: fetched by the phone itself, kept small, and kept for a while (in the cache
 * folder, which Android may empty), so that an answer read again still has them.
 */
class Pictures(private val ctx: Context) {
    private val shown = object : LruCache<String, Bitmap>(24 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024 }
    private val dir = File(ctx.cacheDir, "pictures")

    /** The picture as wide as [width] at most, or its small copy when the page does not give the whole one; null when neither comes. Off the main thread. */
    fun get(p: Pic, width: Int): Bitmap? {
        cached(p, width)?.let { return it }
        for (u in listOf(p.url, p.thumb)) {
            val b = if (u.isBlank()) null else runCatching { decode(bytes(u), width) }.getOrNull()
            if (b != null && b.width >= 48 && b.height >= 48) { shown.put(p.url + "@" + width, b); return b }
        }
        return null
    }

    fun cached(p: Pic, width: Int): Bitmap? = shown.get(p.url + "@" + width)

    private fun bytes(url: String): ByteArray {
        val f = File(dir, MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(40))
        if (f.isFile) runCatching { return f.readBytes().also { f.setLastModified(System.currentTimeMillis()) } }
        val b = ctx.tuc.web.bytes(url)
        runCatching { dir.mkdirs(); f.writeBytes(b); trim() }
        return b
    }

    /** The oldest go when there are too many. */
    private fun trim() {
        val all = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        var sum = 0L
        for (f in all) { sum += f.length(); if (sum > MOST_BYTES) f.delete() }
    }

    private fun decode(b: ByteArray, width: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= width || o.outWidth.toLong() / s * (o.outHeight / s) > MOST_PIXELS) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    /**
     * What the AI is shown of [pics]: small copies side by side on one sheet, each with its number.
     * Those that do not come in [waitMs], or are mere strips, are left out; the ones returned are
     * numbered in their order.
     */
    fun sheet(pics: List<Pic>, waitMs: Long = 4_000): Pair<List<Pic>, TucBrain.Sheet?> {
        if (pics.isEmpty()) return emptyList<Pic>() to null
        val crew = Executors.newFixedThreadPool(6) { r -> Thread(r, "tuc-pictures").apply { isDaemon = true } }
        val got = try {
            // The small copy is enough to judge by, and comes from one quick place.
            crew.invokeAll(pics.map { p -> Callable { p to listOf(p.thumb, p.url).filter { it.isNotBlank() }.firstNotNullOfOrNull { u -> runCatching { decode(bytes(u), CELL_W) }.getOrNull() } } }, waitMs, TimeUnit.MILLISECONDS)
                .mapNotNull { f -> if (f.isCancelled) null else runCatching { f.get() }.getOrNull() }
        } finally { crew.shutdownNow() }
        val good = got.mapNotNull { (p, b) -> if (b == null || b.width < 90 || b.height < 60 || b.width > b.height * 5 || b.height > b.width * 4) null else p.copy(w = if (p.w > 0) p.w else b.width, h = if (p.h > 0) p.h else b.height) to b }
        if (good.isEmpty()) return emptyList<Pic>() to null
        val cols = if (good.size < 3) good.size else 3
        val rows = (good.size + cols - 1) / cols
        val page = Bitmap.createBitmap(cols * (CELL_W + GAP) + GAP, rows * (CELL_H + BAND + GAP) + GAP, Bitmap.Config.ARGB_8888)
        val c = Canvas(page).apply { drawColor(Color.WHITE) }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = BAND * 0.82f; isFakeBoldText = true }
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        good.forEachIndexed { i, (_, b) ->
            val x = GAP + i % cols * (CELL_W + GAP); val y = GAP + i / cols * (CELL_H + BAND + GAP)
            c.drawText("${i + 1}", x.toFloat(), y + BAND * 0.8f, ink)
            val k = minOf(CELL_W / b.width.toFloat(), CELL_H / b.height.toFloat())
            val w = (b.width * k).toInt(); val h = (b.height * k).toInt()
            c.drawBitmap(b, null, Rect(x, y + BAND, x + w, y + BAND + h), smooth)
        }
        val jpeg = Images.jpeg(page, 78)
        return good.map { it.first } to TucBrain.Sheet(jpeg, page.width, page.height).also { page.recycle() }
    }

    private companion object {
        const val CELL_W = 340
        const val CELL_H = 260
        const val BAND = 30
        const val GAP = 10
        const val MOST_BYTES = 40_000_000L
        const val MOST_PIXELS = 6_000_000L
    }
}

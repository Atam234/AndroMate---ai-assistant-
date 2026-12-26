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
    private val shown = object : LruCache<String, Bitmap>(40 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024 }
    private val dir = File(ctx.cacheDir, "pictures")

    /** The picture as wide as [width] at most, or its small copy when the page does not give the whole one; null when neither comes. Off the main thread. */
    fun get(p: Pic, width: Int): Bitmap? {
        cached(p, width)?.let { return it }
        if (p.svg.isNotBlank()) return runCatching { painted(p) }.getOrNull()?.also { shown.put(p.url + "@" + width, it) }
        // For a small tile the small copy will do, and it is on the phone already.
        for (u in if (width <= TILE) listOf(p.thumb, p.url) else listOf(p.url, p.thumb)) {
            val b = if (u.isBlank()) null else runCatching { decode(bytes(u), width) }.getOrNull()
            if (b != null && b.width >= 48 && b.height >= 48) { shown.put(p.url + "@" + width, b); return b }
        }
        return null
    }

    fun cached(p: Pic, width: Int): Bitmap? = shown.get(p.url + "@" + width)

    /** A drawing made for this answer. It cannot load anything: [com.tuc6.core.web.Draw.clean] left only shapes, and no resolver is set. */
    private fun painted(p: Pic): Bitmap {
        val svg = com.caverock.androidsvg.SVG.getFromString(p.svg)
        val h = (WIDE * p.h / p.w.toFloat()).toInt().coerceIn(60, 2 * WIDE)
        svg.documentWidth = WIDE.toFloat(); svg.documentHeight = h.toFloat()
        return Bitmap.createBitmap(WIDE, h, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
    }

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
        val crew = Executors.newFixedThreadPool(8) { r -> Thread(r, "tuc-pictures").apply { isDaemon = true } }
        val got = try {
            // The small copy is enough to judge by, and comes from one quick place.
            crew.invokeAll(pics.map { p -> Callable { p to listOf(p.thumb, p.url).filter { it.isNotBlank() }.firstNotNullOfOrNull { u -> runCatching { decode(bytes(u), CELL_W) }.getOrNull() } } }, waitMs, TimeUnit.MILLISECONDS)
                .mapNotNull { f -> if (f.isCancelled) null else runCatching { f.get() }.getOrNull() }
        } finally { crew.shutdownNow() }
        val good = got.mapNotNull { (p, b) -> if (b == null || b.width < 90 || b.height < 60 || b.width > b.height * 5 || b.height > b.width * 4) null else p.copy(w = if (p.w > 0) p.w else b.width, h = if (p.h > 0) p.h else b.height) to b }
        if (good.isEmpty()) return emptyList<Pic>() to null
        // Twenty-four at full size would be a sheet too big to send quickly: smaller, but each can still be told apart.
        val many = good.size > 12
        val cols = if (good.size < 3) good.size else if (many) 4 else 3
        val cellW = if (many) CELL_W * 4 / 5 else CELL_W; val cellH = if (many) CELL_H * 4 / 5 else CELL_H
        val rows = (good.size + cols - 1) / cols
        val page = Bitmap.createBitmap(cols * (cellW + GAP) + GAP, rows * (cellH + BAND + GAP) + GAP, Bitmap.Config.ARGB_8888)
        val c = Canvas(page).apply { drawColor(Color.WHITE) }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = BAND * 0.82f; isFakeBoldText = true }
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        good.forEachIndexed { i, (_, b) ->
            val x = GAP + i % cols * (cellW + GAP); val y = GAP + i / cols * (cellH + BAND + GAP)
            c.drawText("${i + 1}", x.toFloat(), y + BAND * 0.8f, ink)
            val k = minOf(cellW / b.width.toFloat(), cellH / b.height.toFloat())
            val w = (b.width * k).toInt(); val h = (b.height * k).toInt()
            c.drawBitmap(b, null, Rect(x, y + BAND, x + w, y + BAND + h), smooth)
        }
        val jpeg = Images.jpeg(page, 78)
        return good.map { it.first } to TucBrain.Sheet(jpeg, page.width, page.height).also { page.recycle() }
    }

    /** Fetches the small copies of [pics] ahead of time, for [sheet] and the page. */
    fun warm(pics: List<Pic>) { for (p in pics) ahead.execute { p.thumb.ifBlank { p.url }.takeIf { it.isNotBlank() }?.let { u -> runCatching { bytes(u) } } } }
    private val ahead by lazy { Executors.newFixedThreadPool(8) { r -> Thread(r, "tuc-ahead").apply { isDaemon = true } } }

    /** Pictures side by side, large enough to find things on them; [cells]: where each lies, by its number from 1. */
    class Board(val sheet: TucBrain.Sheet, val cells: Map<Int, com.tuc6.core.model.Rect>)

    companion object {
        /** A picture as wide as an answer. */
        const val WIDE = 900
        /** As many as [board] takes. */
        const val BOARD = 12

        fun board(all: List<Bitmap>): Board {
            val cols = if (all.size < 3) all.size else 3
            val cw = 500; val ch = 380
            val rows = (all.size + cols - 1) / cols
            val page = Bitmap.createBitmap(cols * (cw + GAP) + GAP, rows * (ch + BAND + GAP) + GAP, Bitmap.Config.ARGB_8888)
            val c = Canvas(page).apply { drawColor(Color.WHITE) }
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = BAND * 0.82f; isFakeBoldText = true }
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
            val cells = HashMap<Int, com.tuc6.core.model.Rect>()
            all.forEachIndexed { i, b ->
                val x = GAP + i % cols * (cw + GAP); val y = GAP + i / cols * (ch + BAND + GAP) + BAND
                c.drawText("${i + 1}", x.toFloat(), y - BAND * 0.2f, ink)
                val k = minOf(cw / b.width.toFloat(), ch / b.height.toFloat())
                val w = (b.width * k).toInt(); val h = (b.height * k).toInt()
                c.drawBitmap(b, null, Rect(x, y, x + w, y + h), smooth)
                cells[i + 1] = com.tuc6.core.model.Rect(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat())
            }
            val jpeg = Images.jpeg(page, 82)
            return Board(TucBrain.Sheet(jpeg, page.width, page.height), cells).also { page.recycle() }
        }

        /** A picture among many, this wide at most. */
        const val TILE = 300
        private const val CELL_W = 340
        private const val CELL_H = 260
        private const val BAND = 30
        private const val GAP = 10
        private const val MOST_BYTES = 40_000_000L
        private const val MOST_PIXELS = 6_000_000L
    }
}

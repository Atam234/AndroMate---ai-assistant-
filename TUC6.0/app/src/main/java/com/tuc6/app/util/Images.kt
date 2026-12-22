package com.tuc6.app.util

import android.graphics.Bitmap
import android.graphics.Color
import com.tuc6.core.vision.FrameHash
import java.io.ByteArrayOutputStream

object Images {
    fun scaled(src: Bitmap, w: Int, h: Int): Bitmap =
        if (src.width == w && src.height == h) src else Bitmap.createScaledBitmap(src, w, h, true)

    fun jpeg(b: Bitmap, quality: Int = 80): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /** The 256-bit change hash of a bitmap (FrameHash grid). */
    fun hash(b: Bitmap): LongArray = FrameHash.hash(grey(b, FrameHash.GRID_W, FrameHash.GRID_H))

    /** [b] as [w] x [h] grey values 0..255, row by row. */
    fun grey(b: Bitmap, w: Int, h: Int): IntArray {
        val small = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== b) small.recycle()
        return IntArray(px.size) { (Color.red(px[it]) * 299 + Color.green(px[it]) * 587 + Color.blue(px[it]) * 114) / 1000 }
    }

    /** [b] turned upright, and no longer than [most] on its long side. */
    fun upright(b: Bitmap, degrees: Int, most: Int = Int.MAX_VALUE): Bitmap {
        val s = minOf(1f, most / maxOf(b.width, b.height).toFloat())
        if (degrees == 0 && s == 1f) return b
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postScale(s, s); postRotate(degrees.toFloat()) }, true)
    }
}

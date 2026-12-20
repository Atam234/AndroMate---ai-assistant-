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
    fun hash(b: Bitmap): LongArray {
        val small = Bitmap.createScaledBitmap(b, FrameHash.GRID_W, FrameHash.GRID_H, true)
        val px = IntArray(FrameHash.GRID_W * FrameHash.GRID_H)
        small.getPixels(px, 0, FrameHash.GRID_W, 0, 0, FrameHash.GRID_W, FrameHash.GRID_H)
        val luma = IntArray(px.size) { (Color.red(px[it]) * 299 + Color.green(px[it]) * 587 + Color.blue(px[it]) * 114) / 1000 }
        if (small !== b) small.recycle()
        return FrameHash.hash(luma)
    }
}

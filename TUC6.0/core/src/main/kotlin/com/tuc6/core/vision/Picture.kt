package com.tuc6.core.vision

import kotlin.math.max
import kotlin.math.min

/** Brightness values 0..255, row by row. */
class Plane(val w: Int, val h: Int, val d: FloatArray) {
    /** Between pixels, and the edge pixel outside. */
    fun at(x: Float, y: Float): Float {
        val cx = if (x < 0f) 0f else if (x > w - 1.001f) w - 1.001f else x
        val cy = if (y < 0f) 0f else if (y > h - 1.001f) h - 1.001f else y
        val ix = cx.toInt(); val iy = cy.toInt()
        val fx = cx - ix; val fy = cy - iy
        val i = iy * w + ix
        val top = d[i] + (d[i + 1] - d[i]) * fx
        val low = d[i + w] + (d[i + w + 1] - d[i + w]) * fx
        return top + (low - top) * fy
    }

    /** Half as wide and high; each pixel the mean of four. */
    fun half(): Plane {
        val hw = w / 2; val hh = h / 2
        val o = FloatArray(hw * hh)
        for (y in 0 until hh) { val a = y * 2 * w; for (x in 0 until hw) { val i = a + x * 2; o[y * hw + x] = (d[i] + d[i + 1] + d[i + w] + d[i + w + 1]) * 0.25f } }
        return Plane(hw, hh, o)
    }

    /** The mean inside a box given in shares of the picture. */
    fun mean(x: Float, y: Float, bw: Float, bh: Float): Float {
        val x0 = max(0, (x * w).toInt()); val x1 = min(w - 1, ((x + bw) * w).toInt())
        val y0 = max(0, (y * h).toInt()); val y1 = min(h - 1, ((y + bh) * h).toInt())
        var s = 0f; var n = 0
        for (j in y0..y1) for (i in x0..x1) { s += d[j * w + i]; n++ }
        return if (n == 0) 0f else s / n
    }
}

/**
 * One camera picture for following things: upright, small (about 240 x 320), in grey, with halves
 * of it for big moves, and its two colour planes much coarser ([u], [v], when the camera gives them).
 */
class Picture(val grey: Plane, val u: Plane? = null, val v: Plane? = null) {
    val w: Int get() = grey.w
    val h: Int get() = grey.h
    /** [0] is [grey], each next one half of it. */
    val levels: List<Plane> = buildList { add(grey); while (size < LEVELS && last().w >= 40 && last().h >= 40) add(last().half()) }

    companion object {
        const val LEVELS = 4
        private const val SHORT_SIDE = 240
        private const val COARSE = 8

        /**
         * From the camera's own buffer ([px]: red, green, blue, alpha; [row] bytes a row), turned upright
         * by [turn] degrees clockwise. Made for every picture, so it takes a sample of the pixels and no detour over a bitmap.
         */
        fun fromRgba(px: ByteArray, row: Int, w: Int, h: Int, turn: Int): Picture {
            val f = max(1, (min(w, h) + SHORT_SIDE / 2) / SHORT_SIDE)
            val sw = w / f; val sh = h / f
            val lying = turn == 90 || turn == 270
            val ow = if (lying) sh else sw; val oh = if (lying) sw else sh
            val grey = FloatArray(ow * oh)
            val cw = ow / COARSE + 1; val ch = oh / COARSE + 1
            val u = FloatArray(cw * ch); val v = FloatArray(cw * ch); val n = IntArray(cw * ch)
            val a = f / 4; val b = (f * 3 / 4).coerceAtMost(f - 1) // four samples spread over each block
            for (y in 0 until sh) for (x in 0 until sw) {
                var r = 0; var g = 0; var bl = 0
                for (k in 0..3) {
                    val i = (y * f + if (k < 2) a else b) * row + (x * f + if (k and 1 == 0) a else b) * 4
                    r += px[i].toInt() and 255; g += px[i + 1].toInt() and 255; bl += px[i + 2].toInt() and 255
                }
                val l = (r * 299 + g * 587 + bl * 114) / 4000f
                val ox: Int; val oy: Int
                when (turn) { 90 -> { ox = ow - 1 - y; oy = x } 180 -> { ox = ow - 1 - x; oy = oh - 1 - y } 270 -> { ox = y; oy = oh - 1 - x } else -> { ox = x; oy = y } }
                grey[oy * ow + ox] = l
                val c = oy / COARSE * cw + ox / COARSE
                u[c] += bl / 4f - l; v[c] += r / 4f - l; n[c]++
            }
            for (i in n.indices) if (n[i] > 0) { u[i] /= n[i]; v[i] /= n[i] }
            return Picture(Plane(ow, oh, grey), Plane(cw, ch, u), Plane(cw, ch, v))
        }
    }
}

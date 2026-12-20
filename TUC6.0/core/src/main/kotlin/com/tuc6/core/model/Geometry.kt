package com.tuc6.core.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A point in pixels of the captured frame (screen pixels, or camera image pixels). */
data class Pt(val x: Float, val y: Float) {
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun times(k: Float) = Pt(x * k, y * k)
    fun dot(o: Pt) = x * o.x + y * o.y
    val length: Float get() = sqrt(x * x + y * y)
    val normalized: Pt get() = if (length == 0f) this else Pt(x / length, y / length)
    /** Perpendicular, turned a quarter to the left. */
    val perpendicular: Pt get() = Pt(-y, x)
}

/** A rectangle in pixels: left, top, width, height. */
data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
    val center: Pt get() = Pt(x + w / 2f, y + h / 2f)
    val area: Float get() = max(0f, w) * max(0f, h)

    fun contains(p: Pt) = p.x >= x && p.x <= right && p.y >= y && p.y <= bottom
    fun contains(r: Rect) = r.x >= x && r.y >= y && r.right <= right && r.bottom <= bottom

    fun intersect(o: Rect): Rect? {
        val l = max(x, o.x); val t = max(y, o.y)
        val r = min(right, o.right); val b = min(bottom, o.bottom)
        return if (r > l && b > t) Rect(l, t, r - l, b - t) else null
    }

    fun iou(o: Rect): Float {
        val i = intersect(o)?.area ?: return 0f
        val u = area + o.area - i
        return if (u <= 0f) 0f else i / u
    }

    fun inset(d: Float) = Rect(x + d, y + d, w - 2 * d, h - 2 * d)
    fun union(o: Rect): Rect {
        val l = min(x, o.x); val t = min(y, o.y)
        return Rect(l, t, max(right, o.right) - l, max(bottom, o.bottom) - t)
    }

    fun clampTo(b: Rect): Rect {
        val l = x.coerceIn(b.x, b.right); val t = y.coerceIn(b.y, b.bottom)
        val r = right.coerceIn(b.x, b.right); val bt = bottom.coerceIn(b.y, b.bottom)
        return Rect(l, t, max(0f, r - l), max(0f, bt - t))
    }

    companion object {
        fun ltrb(l: Float, t: Float, r: Float, b: Float) =
            Rect(min(l, r), min(t, b), kotlin.math.abs(r - l), kotlin.math.abs(b - t))
        fun around(p: Pt, half: Float) = Rect(p.x - half, p.y - half, half * 2, half * 2)
    }
}

/**
 * A rectangle in fractions (0..1) of the frame. Every model speaks a different scale
 * (UGround and Qwen 0-1000, Xiaomi-Lens 0-1000 boxes, Gemini [ymin,xmin,ymax,xmax] 0-1000,
 * Nus mark tags 0..1). The parser brings them all here; [toPixels] maps them onto the frame,
 * the way Nus' verify.js maps normalized boxes to physical pixels.
 */
data class NormRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val isPoint: Boolean get() = w <= 0f && h <= 0f
    fun toPixels(frameW: Int, frameH: Int) = Rect(x * frameW, y * frameH, w * frameW, h * frameH)

    companion object {
        fun point(x: Float, y: Float) = NormRect(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f), 0f, 0f)
        fun ltrb(l: Float, t: Float, r: Float, b: Float): NormRect {
            val ll = min(l, r).coerceIn(0f, 1f); val tt = min(t, b).coerceIn(0f, 1f)
            val rr = max(l, r).coerceIn(0f, 1f); val bb = max(t, b).coerceIn(0f, 1f)
            return NormRect(ll, tt, rr - ll, bb - tt)
        }
    }
}

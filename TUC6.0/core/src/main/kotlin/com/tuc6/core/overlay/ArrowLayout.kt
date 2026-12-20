package com.tuc6.core.overlay

import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import kotlin.math.max
import kotlin.math.min

/**
 * Where the sign goes and how the arrow bends, ported from bigarrow (Placement.swift and
 * ArrowGeometry.swift) and scaled for a phone: try eight directions at several reaches, keep the
 * sign on the screen and off the target and off other marks, then bow the shaft away from the edges.
 */
object ArrowLayout {
    enum class Direction(val v: Pt) {
        TOP(Pt(0f, -1f)), BOTTOM(Pt(0f, 1f)), LEFT(Pt(-1f, 0f)), RIGHT(Pt(1f, 0f)),
        TOP_LEFT(Pt(-1f, -1f).normalized), TOP_RIGHT(Pt(1f, -1f).normalized),
        BOTTOM_LEFT(Pt(-1f, 1f).normalized), BOTTOM_RIGHT(Pt(1f, 1f).normalized),
    }

    data class Arrow(
        val sign: Rect,
        val tail: Pt,
        val control: Pt,
        val tip: Pt,
        val headLeft: Pt,
        val headRight: Pt,
        val shaftEnd: Pt,
        val direction: Direction,
    )

    private val REACH_SCALES = floatArrayOf(1.0f, 0.75f, 1.4f, 0.55f, 1.9f)
    private const val BEND = 0.22f
    private const val MIN_LEAVE = 0.25f

    /**
     * Lays out one arrow at [target] with a sign of [signSize] (w, h) inside [screen], avoiding [others].
     * [unit] is the stroke scale in pixels (about 2 dp worth): head and gaps grow with it.
     */
    fun layout(target: Rect, signW: Float, signH: Float, screen: Rect, others: List<Rect> = emptyList(), unit: Float = 6f): Arrow {
        val margin = unit * 3
        val keepOut = Rect(target.x - unit * 2, target.y - unit * 2, target.w + unit * 4, target.h + unit * 4)
        val baseReach = max(unit * 18, min(screen.w, screen.h) * 0.16f)
        val bounds = screen.inset(margin)
        var best: Pair<Rect, Direction>? = null
        var bestCost = Float.MAX_VALUE
        for (scale in REACH_SCALES) for (d in preferred(target, screen)) {
            val sign = signRect(signW, signH, keepOut, d, baseReach * scale)
            if (!bounds.contains(sign)) continue
            val cost = others.sumOf { (it.intersect(sign)?.area ?: 0f).toDouble() }.toFloat() * 0.05f +
                (sign.center - target.center).length * 0.01f + scale
            if (cost < bestCost) { bestCost = cost; best = sign to d }
        }
        val (sign, dir) = best ?: (fallbackSign(signW, signH, target, bounds) to Direction.BOTTOM)
        return geometry(sign, target, screen, unit, dir)
    }

    /** Directions that point into the larger free side of the screen first. */
    private fun preferred(target: Rect, screen: Rect): List<Direction> {
        val c = target.center
        return Direction.entries.sortedByDescending { d ->
            val room = Pt(if (d.v.x < 0) c.x - screen.x else screen.right - c.x, if (d.v.y < 0) c.y - screen.y else screen.bottom - c.y)
            room.x * kotlin.math.abs(d.v.x) + room.y * kotlin.math.abs(d.v.y)
        }
    }

    private fun signRect(w: Float, h: Float, keepOut: Rect, d: Direction, reach: Float): Rect {
        val c = keepOut.center
        val edge = Pt(c.x + d.v.x * (keepOut.w / 2 + reach), c.y + d.v.y * (keepOut.h / 2 + reach))
        val x = edge.x - w / 2 + d.v.x * w / 2
        val y = edge.y - h / 2 + d.v.y * h / 2
        return Rect(x, y, w, h)
    }

    private fun fallbackSign(w: Float, h: Float, target: Rect, bounds: Rect): Rect {
        val below = target.bottom + 24f
        val y = if (below + h <= bounds.bottom) below else max(bounds.y, target.y - 24f - h)
        val x = (target.center.x - w / 2).coerceIn(bounds.x, max(bounds.x, bounds.right - w))
        return Rect(x, y, w, h)
    }

    /** The shaft leaves the sign edge facing the target, bows, and ends in a head just outside it. */
    private fun geometry(sign: Rect, target: Rect, screen: Rect, unit: Float, dir: Direction): Arrow {
        val tail = edgePoint(sign, target.center)
        val tip = edgePoint(target.inset(-unit), tail)
        val normal = (tip - tail).normalized
        val control = controlPoint(tail, tip, normal, screen)
        val direction = (tip - control).normalized
        val headLength = unit * 4.5f
        val headWidth = unit * 4f
        val base = tip - direction * headLength
        val side = direction.perpendicular * (headWidth / 2)
        return Arrow(sign, tail, control, tip, base + side, base - side, tip - direction * (headLength * 0.7f), dir)
    }

    /** Where the line from the centre of [r] toward [toward] leaves [r]. */
    fun edgePoint(r: Rect, toward: Pt): Pt {
        val c = r.center
        val d = toward - c
        if (d.x == 0f && d.y == 0f) return c
        val tx = if (d.x != 0f) (r.w / 2) / kotlin.math.abs(d.x) else Float.MAX_VALUE
        val ty = if (d.y != 0f) (r.h / 2) / kotlin.math.abs(d.y) else Float.MAX_VALUE
        val t = min(min(tx, ty), 1f)
        return c + d * t
    }

    /** bigarrow: bow to the side furthest from the screen edges, and head away from the sign first. */
    fun controlPoint(tail: Pt, tip: Pt, leaving: Pt, bounds: Rect): Pt {
        val chord = tip - tail
        val mid = tail + chord * 0.5f
        val offset = chord.perpendicular.normalized * (chord.length * BEND)
        var best = listOf(mid + offset, mid - offset).maxBy { clearance(it, bounds) }
        val outwards = (best - tail).dot(leaving)
        val wanted = chord.length * MIN_LEAVE
        if (outwards < wanted) best += leaving * (wanted - outwards)
        return Pt(best.x.coerceIn(bounds.x, bounds.right), best.y.coerceIn(bounds.y, bounds.bottom))
    }

    private fun clearance(p: Pt, b: Rect) = minOf(p.x - b.x, b.right - p.x, p.y - b.y, b.bottom - p.y)

    /** A point on the quadratic curve at t in 0..1, for drawing the shaft on. */
    fun quad(a: Pt, c: Pt, b: Pt, t: Float): Pt = a * ((1 - t) * (1 - t)) + c * (2 * (1 - t) * t) + b * (t * t)
}

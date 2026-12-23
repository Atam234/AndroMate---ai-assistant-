package com.tuc6.core.vision

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A move in the picture: turned, made bigger or smaller, and shifted. x' = a x - b y + tx, y' = b x + a y + ty. */
data class Similar(val a: Float, val b: Float, val tx: Float, val ty: Float) {
    fun x(px: Float, py: Float) = a * px - b * py + tx
    fun y(px: Float, py: Float) = b * px + a * py + ty
    val scale: Float get() = hypot(a, b)
    val angle: Float get() = atan2(b, a)
    /** This move, then [o]. */
    fun then(o: Similar) = Similar(o.a * a - o.b * b, o.b * a + o.a * b, o.x(tx, ty), o.y(tx, ty))

    companion object { val NONE = Similar(1f, 0f, 0f, 0f) }
}

/**
 * How the whole view moved from one picture to the next. A hundred corners spread over the picture
 * are looked up in the next one (Lucas and Kanade, coarse to fine), and the one move that most of
 * them agree on is the camera's; things that move by themselves, and slips, are outvoted.
 */
object Flow {
    /** [sure]: enough corners agreed. */
    class Move(val by: Similar, val sure: Boolean, val agreed: Int, val asked: Int)

    /** [guess]: where the phone's own turn puts a point, when known: it makes fast swings easy. */
    fun between(p: Picture, q: Picture, guess: ((Float, Float) -> Pair<Float, Float>)? = null): Move {
        val pts = corners(p)
        val n = pts.size / 2
        if (n < 8) return Move(Similar.NONE, false, 0, n)
        val to = FloatArray(pts.size); val ok = BooleanArray(n)
        for (i in 0 until n) {
            val x = pts[2 * i]; val y = pts[2 * i + 1]
            val g = guess?.invoke(x, y)
            ok[i] = follow(p, q, x, y, g?.first ?: x, g?.second ?: y, to, i)
        }
        return agree(pts, to, ok, n)
    }

    /** The strongest corner of each cell of a grid, so that no part of the view has all the say. x, y, x, y... */
    fun corners(p: Picture, most: Int = 120): FloatArray {
        val g = p.levels.getOrElse(1) { p.grey }
        val k = p.w.toFloat() / g.w
        val w = g.w; val h = g.h; val d = g.d
        val cell = max(8, w / 12)
        val found = ArrayList<FloatArray>()
        var cy = BORDER
        while (cy < h - BORDER) {
            var cx = BORDER
            while (cx < w - BORDER) {
                var best = 0f; var bx = 0; var by = 0
                for (y in cy until min(cy + cell, h - BORDER)) for (x in cx until min(cx + cell, w - BORDER)) {
                    var xx = 0f; var yy = 0f; var xy = 0f
                    for (j in -1..1) for (i in -1..1) {
                        val o = (y + j) * w + x + i
                        val gx = d[o + 1] - d[o - 1]; val gy = d[o + w] - d[o - w]
                        xx += gx * gx; yy += gy * gy; xy += gx * gy
                    }
                    val s = (xx + yy) * 0.5f - sqrt((xx - yy) * (xx - yy) * 0.25f + xy * xy)
                    if (s > best) { best = s; bx = x; by = y }
                }
                if (best > MIN_CORNER) found += floatArrayOf((bx + 0.5f) * k - 0.5f, (by + 0.5f) * k - 0.5f, best)
                cx += cell
            }
            cy += cell
        }
        found.sortByDescending { it[2] }
        val n = min(most, found.size)
        return FloatArray(n * 2) { found[it / 2][it % 2] }
    }

    private const val R = 5
    private const val SIDE = 2 * R + 1

    /** Finds the patch round ([x], [y]) of [p] in [q], starting at ([sx], [sy]). Writes the place into [out]. */
    private fun follow(p: Picture, q: Picture, x: Float, y: Float, sx: Float, sy: Float, out: FloatArray, at: Int): Boolean {
        val t = FloatArray(SIDE * SIDE); val gx = FloatArray(SIDE * SIDE); val gy = FloatArray(SIDE * SIDE)
        val top = min(p.levels.size, q.levels.size) - 1
        var ux = (sx - x) / (1 shl top); var uy = (sy - y) / (1 shl top)
        var err = Float.MAX_VALUE
        for (l in top downTo 0) {
            val a = p.levels[l]; val b = q.levels[l]
            val s = 1f / (1 shl l)
            val px = (x + 0.5f) * s - 0.5f; val py = (y + 0.5f) * s - 0.5f
            var xx = 0f; var yy = 0f; var xy = 0f; var mean = 0f
            var i = 0
            for (j in -R..R) for (k in -R..R) {
                val v = a.at(px + k, py + j)
                t[i] = v; mean += v
                val dx = (a.at(px + k + 1, py + j) - a.at(px + k - 1, py + j)) * 0.5f
                val dy = (a.at(px + k, py + j + 1) - a.at(px + k, py + j - 1)) * 0.5f
                gx[i] = dx; gy[i] = dy; xx += dx * dx; yy += dy * dy; xy += dx * dy
                i++
            }
            mean /= t.size
            val det = xx * yy - xy * xy
            if (det < 1f) { if (l > 0) { ux *= 2; uy *= 2; continue } else return false }
            var turn = 0
            while (turn++ < STEPS) {
                val qx = px + ux; val qy = py + uy
                if (qx < 0 || qy < 0 || qx > b.w - 1 || qy > b.h - 1) return false
                var m2 = 0f
                i = 0
                val v = SCRATCH.get()!!
                for (j in -R..R) for (k in -R..R) { v[i] = b.at(qx + k, qy + j); m2 += v[i]; i++ }
                m2 /= v.size
                var ex = 0f; var ey = 0f; var e = 0f
                for (o in v.indices) { val dif = (t[o] - mean) - (v[o] - m2); ex += dif * gx[o]; ey += dif * gy[o]; e += abs(dif) }
                err = e / v.size
                val mx = (yy * ex - xy * ey) / det; val my = (xx * ey - xy * ex) / det
                ux += mx; uy += my
                if (abs(mx) + abs(my) < 0.03f) break
            }
            if (l > 0) { ux *= 2; uy *= 2 }
        }
        out[2 * at] = x + ux; out[2 * at + 1] = y + uy
        return err < MOST_ERROR
    }
    private val SCRATCH = ThreadLocal.withInitial { FloatArray(SIDE * SIDE) }

    /** The move most points agree on: tried from pairs of points, then fitted to all that agree. */
    private fun agree(a: FloatArray, b: FloatArray, ok: BooleanArray, n: Int): Move {
        val good = (0 until n).filter { ok[it] }
        if (good.size < 8) return Move(Similar.NONE, false, good.size, n)
        var seed = 12345
        fun next(m: Int): Int { seed = seed * 1103515245 + 12345; return ((seed ushr 16) and 0x7fff) % m }
        var best = Similar.NONE; var most = -1
        repeat(TRIES) {
            val i = good[next(good.size)]; val j = good[next(good.size)]
            val dx = a[2 * j] - a[2 * i]; val dy = a[2 * j + 1] - a[2 * i + 1]
            val len = dx * dx + dy * dy
            if (len < 400f) return@repeat
            val ex = b[2 * j] - b[2 * i]; val ey = b[2 * j + 1] - b[2 * i + 1]
            val ca = (dx * ex + dy * ey) / len; val cb = (dx * ey - dy * ex) / len
            val s = hypot(ca, cb)
            if (s < 0.7f || s > 1.4f) return@repeat
            val m = Similar(ca, cb, b[2 * i] - (ca * a[2 * i] - cb * a[2 * i + 1]), b[2 * i + 1] - (cb * a[2 * i] + ca * a[2 * i + 1]))
            val c = good.count { near(m, a, b, it) }
            if (c > most) { most = c; best = m }
        }
        if (most < 8) return Move(Similar.NONE, false, max(0, most), n)
        repeat(2) { best = fit(a, b, good.filter { near(best, a, b, it) }) ?: best }
        val agreed = good.count { near(best, a, b, it) }
        return Move(best, agreed >= 10 && agreed >= good.size * 0.35f && agreed >= n * 0.2f, agreed, n)
    }

    private fun near(m: Similar, a: FloatArray, b: FloatArray, i: Int): Boolean {
        val dx = m.x(a[2 * i], a[2 * i + 1]) - b[2 * i]; val dy = m.y(a[2 * i], a[2 * i + 1]) - b[2 * i + 1]
        return dx * dx + dy * dy < NEAR * NEAR
    }

    /** Least squares over the points [use]. */
    private fun fit(a: FloatArray, b: FloatArray, use: List<Int>): Similar? {
        if (use.size < 4) return null
        var ax = 0f; var ay = 0f; var bx = 0f; var by = 0f
        for (i in use) { ax += a[2 * i]; ay += a[2 * i + 1]; bx += b[2 * i]; by += b[2 * i + 1] }
        val n = use.size; ax /= n; ay /= n; bx /= n; by /= n
        var c = 0f; var s = 0f; var len = 0f
        for (i in use) {
            val px = a[2 * i] - ax; val py = a[2 * i + 1] - ay; val qx = b[2 * i] - bx; val qy = b[2 * i + 1] - by
            c += px * qx + py * qy; s += px * qy - py * qx; len += px * px + py * py
        }
        if (len < 1f) return null
        val ca = c / len; val cb = s / len
        return Similar(ca, cb, bx - (ca * ax - cb * ay), by - (cb * ax + ca * ay))
    }

    private const val BORDER = 4
    private const val MIN_CORNER = 60f
    private const val STEPS = 8
    private const val MOST_ERROR = 14f
    private const val TRIES = 80
    private const val NEAR = 2.2f
}

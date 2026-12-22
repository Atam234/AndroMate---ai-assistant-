package com.tuc6.core.vision

import kotlin.math.abs

/**
 * Where everything in one camera picture is by now: how far the view has moved since [first], added
 * up over the pictures that came after it. An answer takes a second or two to come, and the hand
 * holding the phone does not wait for it.
 */
class ViewFollower(first: IntArray) {
    private var key = first
    private var keyX = 0f
    private var keyY = 0f
    /** The move since the first picture, as a share of its width and height. */
    @Volatile var dx = 0f; private set
    @Volatile var dy = 0f; private set
    /** How many pictures in a row looked like somewhere else. */
    @Volatile var lost = 0; private set

    @Synchronized fun next(now: IntArray) {
        val m = Shift.between(key, now)
        if (!m.sure) { lost++; return }
        lost = 0
        dx = keyX + m.dx; dy = keyY + m.dy
        // A new reference only after a real move: comparing with the same picture adds up no errors.
        if (abs(m.dx) * Shift.W > REKEY || abs(m.dy) * Shift.H > REKEY) { key = now; keyX = dx; keyY = dy }
    }

    private companion object { const val REKEY = 2.5f }
}

/**
 * How far the camera picture moved from one look to the next, so an arrow stays on a thing the
 * object detector has no name for. Two tiny grey pictures are slid over each other until they
 * match best (block matching), then the answer is refined between pixels.
 */
object Shift {
    const val W = 64
    const val H = 48
    private const val REACH = 8

    /** [dx], [dy] as a share of the picture's width and height. [sure]: the pictures really show the same view. */
    data class Move(val dx: Float, val dy: Float, val sure: Boolean)

    /** [a] then [b], each [W] x [H] grey values 0..255, row by row. */
    fun between(a: IntArray, b: IntArray): Move {
        val cost = Array(REACH * 2 + 1) { FloatArray(REACH * 2 + 1) }
        var bx = 0; var by = 0
        var sum = 0f
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) {
            val c = differ(a, b, dx, dy)
            cost[dy + REACH][dx + REACH] = c
            sum += c
            // A tie (a blank wall) means no movement was seen.
            val best = cost[by + REACH][bx + REACH]
            if (c < best - 0.01f || (abs(c - best) <= 0.01f && abs(dx) + abs(dy) < abs(bx) + abs(by))) { bx = dx; by = dy }
        }
        val best = cost[by + REACH][bx + REACH]
        val mean = sum / (cost.size * cost.size)
        val fx = refine(cost[by + REACH], bx + REACH)
        val fy = refine(FloatArray(cost.size) { cost[it][bx + REACH] }, by + REACH)
        val edge = abs(bx) == REACH || abs(by) == REACH
        return Move((bx + fx) / W, (by + fy) / H, sure = !edge && best < mean * 0.7f && best < 28f)
    }

    /** Mean difference when [b] is [a] moved by ([dx], [dy]); overall brightness changes do not count. */
    private fun differ(a: IntArray, b: IntArray, dx: Int, dy: Int): Float {
        val x0 = maxOf(0, -dx); val x1 = minOf(W, W - dx)
        val y0 = maxOf(0, -dy); val y1 = minOf(H, H - dy)
        val n = (x1 - x0) * (y1 - y0)
        var light = 0
        for (y in y0 until y1) for (x in x0 until x1) light += b[(y + dy) * W + x + dx] - a[y * W + x]
        val off = light / n
        var d = 0
        for (y in y0 until y1) for (x in x0 until x1) d += abs(b[(y + dy) * W + x + dx] - a[y * W + x] - off)
        return d.toFloat() / n
    }

    /** The lowest point of the curve through the best cost and its two neighbours. */
    private fun refine(c: FloatArray, i: Int): Float {
        if (i <= 0 || i >= c.size - 1) return 0f
        val bend = c[i - 1] - 2 * c[i] + c[i + 1]
        return if (bend <= 0.001f) 0f else ((c[i - 1] - c[i + 1]) / (2 * bend)).coerceIn(-0.5f, 0.5f)
    }
}

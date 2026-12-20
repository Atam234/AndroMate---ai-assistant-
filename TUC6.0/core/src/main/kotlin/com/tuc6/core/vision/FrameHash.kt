package com.tuc6.core.vision

/**
 * "Did the screen change?" without sending anything anywhere: a 256-bit difference hash of a
 * 17x16 grayscale thumbnail, compared by Hamming distance (Nus verify.js: 6 bits of 256).
 * Used to skip identical frames in live mode and to notice that a lesson step was done.
 */
object FrameHash {
    const val GRID_W = 17
    const val GRID_H = 16
    const val CHANGE_THRESHOLD = 6

    /** [luma] is a GRID_W x GRID_H thumbnail, row by row, values 0..255. */
    fun hash(luma: IntArray): LongArray {
        require(luma.size == GRID_W * GRID_H) { "need a ${GRID_W}x$GRID_H thumbnail" }
        val bits = LongArray(4)
        var i = 0
        for (y in 0 until GRID_H) for (x in 0 until GRID_W - 1) {
            if (luma[y * GRID_W + x] > luma[y * GRID_W + x + 1]) bits[i / 64] = bits[i / 64] or (1L shl (i % 64))
            i++
        }
        return bits
    }

    fun distance(a: LongArray, b: LongArray): Int = a.indices.sumOf { java.lang.Long.bitCount(a[it] xor b[it]) }

    fun changed(a: LongArray?, b: LongArray?): Boolean = a == null || b == null || distance(a, b) > CHANGE_THRESHOLD

    /** Box-filter any ARGB or gray image down to the grid. [pixel] returns 0..255 luma at (x, y). */
    fun thumbnail(width: Int, height: Int, pixel: (Int, Int) -> Int): IntArray {
        val out = IntArray(GRID_W * GRID_H)
        for (gy in 0 until GRID_H) for (gx in 0 until GRID_W) {
            val x0 = gx * width / GRID_W; val x1 = maxOf(x0 + 1, (gx + 1) * width / GRID_W)
            val y0 = gy * height / GRID_H; val y1 = maxOf(y0 + 1, (gy + 1) * height / GRID_H)
            var sum = 0L; var n = 0
            val step = maxOf(1, (x1 - x0) / 8)
            var y = y0
            while (y < y1) { var x = x0; while (x < x1) { sum += pixel(x, y); n++; x += step }; y += step }
            out[gy * GRID_W + gx] = if (n == 0) 0 else (sum / n).toInt()
        }
        return out
    }
}

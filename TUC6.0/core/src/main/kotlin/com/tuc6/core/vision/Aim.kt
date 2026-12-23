package com.tuc6.core.vision

import kotlin.math.sqrt

/**
 * Which way the phone's camera looks, from its motion sensors. A thing that was seen has a bearing,
 * a direction in the room, so when the phone swings away and back TUC knows which way it is.
 *
 * [r]: the phone's axes in the room, 3 x 3, as Android's rotation matrix gives them (x right, y up
 * along the screen, z out of it). [f]: the lens' focal length in widths of the upright picture.
 */
class Aim(private val r: FloatArray, private val f: Float) {
    /** The direction in the room of a place in the picture, in shares of its width and height; [tall]: height / width. */
    fun bearing(x: Float, y: Float, tall: Float): FloatArray {
        val dx = (x - 0.5f) / f; val dy = -(y - 0.5f) * tall / f
        val n = sqrt(dx * dx + dy * dy + 1f)
        val a = dx / n; val b = dy / n; val c = -1f / n
        return FloatArray(3) { r[3 * it] * a + r[3 * it + 1] * b + r[3 * it + 2] * c }
    }

    /** Where in the picture that direction is now; far outside of it when it is beside or behind the phone. */
    fun place(b: FloatArray, tall: Float): FloatArray {
        val x = r[0] * b[0] + r[3] * b[1] + r[6] * b[2]
        val y = r[1] * b[0] + r[4] * b[1] + r[7] * b[2]
        val z = r[2] * b[0] + r[5] * b[1] + r[8] * b[2]
        if (z > -0.15f) { // beside or behind: only the way to turn matters
            val n = sqrt(x * x + y * y).coerceAtLeast(1e-3f)
            return floatArrayOf(0.5f + FAR * x / n, 0.5f - FAR * y / n / tall)
        }
        return floatArrayOf(0.5f + f * x / -z, 0.5f - f * y / -z / tall)
    }

    private companion object { const val FAR = 6f }
}

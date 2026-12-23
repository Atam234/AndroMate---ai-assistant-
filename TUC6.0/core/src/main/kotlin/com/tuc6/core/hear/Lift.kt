package com.tuc6.core.hear

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Makes a quiet voice loud enough for a speech model, piece by piece as the sound comes in (16 kHz).
 *
 * It goes by how loud the voice is, not by the loudest moment: a tap on the phone, the click of a cup
 * or the hum of a table used to count as the voice, and then a soft order right after it was hardly
 * lifted at all (measured in docs/wake-eval.md). So the low rumble is taken out first, something
 * shorter than 30 ms does not count, and a voice that sinks at the end of the sentence is lifted
 * again soon. What still gets too loud is bent, not cut.
 */
class Lift(/** The most it lifts; may change while it runs. */ var most: Float = 150f) {
    private val rumble = Biquad.highPass(100f)
    private var level = 0f
    private var gain = 0f
    private var before = 0f
    private var beforeThat = 0f

    /** Scales the first [n] samples of [pcm] in place. Whole steps of 10 ms work best. */
    fun process(pcm: ShortArray, n: Int = pcm.size) {
        val x = FloatArray(STEP)
        var i = 0
        while (i < n) {
            val k = minOf(STEP, n - i)
            var sum = 0f
            for (j in 0 until k) { x[j] = rumble.next(pcm[i + j] / 32768f); sum += x[j] * x[j] }
            val now = sqrt(sum / k)
            val steady = minOf(now, before, beforeThat)
            beforeThat = before; before = now
            level = if (steady > level) steady else level * KEEP + steady * (1 - KEEP)
            val want = (TARGET / maxOf(level, 1e-5f)).coerceIn(1f, maxOf(1f, most))
            gain = if (gain == 0f || want < gain) want else gain + (want - gain) * RISE
            for (j in 0 until k) {
                val y = x[j] * gain
                val m = abs(y)
                pcm[i + j] = ((if (m > KNEE) sign(y) * (KNEE + (1 - KNEE) * tanh((m - KNEE) / (1 - KNEE))) else y) * 32767f).toInt().toShort()
            }
            i += k
        }
    }

    companion object {
        private const val STEP = 160
        /** How loud a voice is to arrive (RMS). */
        private const val TARGET = 0.18f
        private const val KEEP = 0.97f
        private const val RISE = 0.12f
        private const val KNEE = 0.7f

        /** The most to lift one order in a room of [roomDb]: its hush may come up to -42 dB, or 12 times in a loud one. */
        fun mostIn(roomDb: Float): Float = 10f.pow((-42f - roomDb) / 20f).coerceIn(12f, 150f)

        /** A whole recording from a room of [roomDb], lifted; the original stays as it is. */
        fun all(pcm: ShortArray, roomDb: Float): ShortArray = pcm.copyOf().also { Lift(mostIn(roomDb)).process(it) }
    }
}

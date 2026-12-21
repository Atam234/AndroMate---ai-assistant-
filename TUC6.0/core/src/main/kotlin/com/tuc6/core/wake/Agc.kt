package com.tuc6.core.wake

import kotlin.math.abs

/**
 * Software automatic gain control for the wake-word ear, so the name need not be shouted: a quiet
 * voice across the room is lifted toward the level the keyword model learned on.
 *
 * Peak envelope with instant attack (a sudden loud word never clips) and about a second of release.
 * The gain never cuts (at least 1) and never lifts more than [maxGain], so silence stays quiet.
 * Same maths as the evaluation script that chose these numbers (docs/wake-eval.md): on synthetic
 * voices 30 times quieter than normal, the name was heard 88 of 99 times with it, 79 without.
 */
class Agc(
    private val target: Float = 0.35f,
    private val maxGain: Float = 12f,
    private val release: Float = 0.99f,
    private val floor: Float = 0.0015f,
) {
    var envelope = 0f; private set
    var gain = 1f; private set

    /** Scales the first [n] samples of [x] (range -1..1) in place, in blocks of 10 ms at 16 kHz. */
    fun process(x: FloatArray, n: Int = x.size) {
        var i = 0
        while (i < n) {
            val end = minOf(n, i + BLOCK)
            var peak = 0f
            for (j in i until end) { val a = abs(x[j]); if (a > peak) peak = a }
            envelope = if (peak > envelope) peak else envelope * release
            val want = (target / maxOf(envelope, floor)).coerceIn(1f, maxGain)
            gain = if (want < gain) want else gain + (want - gain) * RISE
            for (j in i until end) x[j] = (x[j] * gain).coerceIn(-1f, 1f)
            i = end
        }
    }

    companion object {
        const val BLOCK = 160
        private const val RISE = 0.05f
    }
}

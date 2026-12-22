package com.tuc6.core.hear

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** A second-order Butterworth filter at 16 kHz; it remembers the sound before. */
class Biquad private constructor(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
    private var z1 = 0f
    private var z2 = 0f

    fun next(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    companion object {
        fun highPass(hz: Float): Biquad = of(hz) { c -> Triple((1 + c) / 2, -(1 + c), (1 + c) / 2) }
        fun lowPass(hz: Float): Biquad = of(hz) { c -> Triple((1 - c) / 2, 1 - c, (1 - c) / 2) }

        private fun of(hz: Float, top: (Double) -> Triple<Double, Double, Double>): Biquad {
            val w = 2 * PI * hz / Endpointer.RATE
            val alpha = sin(w) / sqrt(2.0)
            val (b0, b1, b2) = top(cos(w))
            val a0 = 1 + alpha
            return Biquad((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b2 / a0).toFloat(), (-2 * cos(w) / a0).toFloat(), ((1 - alpha) / a0).toFloat())
        }
    }
}

/**
 * Loudness in dB of what lies above 500 Hz, for sound that comes in piece by piece. A room hums and
 * rumbles far below that and drowns a whisper there; a whisper is all breath, up here.
 */
class SpeechBand {
    private val high = Biquad.highPass(500f)

    fun loudness(pcm: ShortArray, from: Int, to: Int): Float {
        var sum = 0.0
        for (i in from until to) { val v = high.next(pcm[i] / 32768f).toDouble(); sum += v * v }
        val mean = sum / maxOf(1, to - from)
        return if (mean <= 0.0) NoiseFloor.SILENCE_DB else (10 * log10(mean)).toFloat().coerceAtLeast(NoiseFloor.SILENCE_DB)
    }
}

/**
 * Tells a whisper from a voice. Whoever speaks aloud, however softly, has vocal cords that swing 70
 * to 400 times a second; in a whisper there is only breath, and nothing in the sound repeats. On
 * synthetic speech at the loudness of a phone's microphone, whispers had no repeating part at all
 * and nine of ten voices had 12 % or more, next to a fan too (docs/wake-eval.md).
 */
object Whisper {
    /** The share of voice below which it is a whisper. */
    private const val GATE = 0.08f
    private const val DOWN = 4 // to 4 kHz: enough to see a pitch
    private const val FRAME = 160 // 40 ms
    private const val HOP = 40 // 10 ms
    private const val SHORTEST = 10 // 400 Hz
    private const val LONGEST = 57 // 70 Hz
    private const val REPEATS = 0.8f

    /** How much of the loud part of [pcm] repeats at the pitch of a voice, 0..1. */
    fun voiced(pcm: ShortArray, from: Int = 0, to: Int = pcm.size): Float {
        val n = (to - from) / DOWN
        val frames = (n - FRAME - LONGEST) / HOP + 1
        if (frames < 1) return 0f
        val low = FloatArray(n)
        val breath = FloatArray(n) // energy above 500 Hz: when someone speaks, whichever way
        val hum = Biquad.highPass(150f); val top = Biquad.lowPass(1000f); val high = Biquad.highPass(500f)
        for (i in 0 until n * DOWN) {
            val x = pcm[from + i] / 32768f
            val y = top.next(hum.next(x)); val h = high.next(x)
            if (i % DOWN == 0) low[i / DOWN] = y
            breath[i / DOWN] += h * h
        }
        val loud = FloatArray(frames) { f -> var e = 0f; for (i in 0 until FRAME) e += breath[f * HOP + i]; e }
        val need = (loud.maxOrNull() ?: 0f) * 0.05f
        if (need <= 0f) return 0f
        var spoken = 0; var voiced = 0
        for (f in 0 until frames) if (loud[f] > need) { spoken++; if (repeats(low, f * HOP)) voiced++ }
        return voiced / maxOf(1, spoken).toFloat()
    }

    private fun repeats(x: FloatArray, at: Int): Boolean {
        var e0 = 1e-20f
        for (i in at until at + FRAME) e0 += x[i] * x[i]
        for (lag in SHORTEST..LONGEST) {
            var ab = 0f; var bb = 1e-20f
            for (i in at until at + FRAME) { val b = x[i + lag]; ab += x[i] * b; bb += b * b }
            if (ab > REPEATS * sqrt(e0 * bb)) return true
        }
        return false
    }

    /** Someone speaks in [pcm], and it is a whisper. That someone speaks must be known already. */
    fun isIn(pcm: ShortArray, from: Int = 0, to: Int = pcm.size): Boolean = voiced(pcm, from, to) < GATE

    /**
     * Said quietly in a quiet place ([voice] and [room]: dB above 500 Hz): the answer should be soft
     * too. A voice in a noisy street can look like a whisper; it must not get a whispered answer.
     */
    fun wantsSoft(voice: Float, room: Float): Boolean = voice < -42f && room < -58f
}

/**
 * Follows a talk with no end, such as Live: is what is being said now, or was said last, whispered
 * so quietly that the answer should be soft too?
 */
class Hush {
    @Volatile var soft = false; private set
    private val said = ShortArray(Endpointer.RATE * 2)
    private var size = 0
    private var judged = 0
    private var loudest = NoiseFloor.SILENCE_DB

    /** [n] more samples, [db] loud above 500 Hz in a room of [room]. [speaking]: someone talks now. */
    fun add(pcm: ShortArray, n: Int, speaking: Boolean, db: Float, room: Float) {
        if (!speaking) { size = 0; judged = 0; loudest = NoiseFloor.SILENCE_DB; return }
        if (size + n > said.size) { said.copyInto(said, 0, size + n - said.size, size); size = said.size - n }
        pcm.copyInto(said, size, 0, n)
        size += n; judged += n
        loudest = maxOf(loudest, db)
        if (judged < Endpointer.RATE / 2) return
        judged = 0
        soft = Whisper.isIn(said, 0, size) && Whisper.wantsSoft(loudest, room)
    }
}

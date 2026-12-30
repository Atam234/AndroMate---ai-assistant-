package com.tuc6.core.hear

import com.tuc6.core.wake.MelEar
import kotlin.math.exp
import kotlin.math.ln

/**
 * How far someone's voice rises above the room, looked at in 40 bands of hearing one by one.
 *
 * One figure for the loudness of everything hides a soft voice: most of it lies in a few narrow
 * bands, and the hush of the room in all the others outweighs it. Half of all quiet orders were
 * never noticed that way (docs/wake-eval.md). So each band has a noise floor of its own, and only
 * the few that rise the most count. A soft voice shows low down, a whisper high up, a fan nowhere,
 * since it is as loud now as it was a moment ago. The room is remembered in [room].
 */
class Bands(private val room: NoiseFloor) {
    private val ear = MelEar()
    private val now = FloatArray(MelEar.BANDS)
    private val power = FloatArray(MelEar.BANDS)
    /** The last 40 ms as they came. */
    private val just = Array(4) { FloatArray(MelEar.BANDS) }
    private val rise = FloatArray(MelEar.BANDS)
    private var x = FloatArray(Endpointer.STEP)
    private var lines = 0

    /** How far the voice is above the room, in dB; 0 as long as that cannot be said. */
    var over = 0f; private set

    /** Hears the samples [from] until [to]. [known]: this is a voice, or TUC's own chime, so it says little about the room. */
    fun add(pcm: ShortArray, from: Int, to: Int, known: Boolean = false): Float {
        val n = to - from
        if (x.size < n) x = FloatArray(n)
        var any = false
        for (i in 0 until n) { val v = pcm[from + i]; if (v.toInt() != 0) any = true; x[i] = v / 32768f }
        // A microphone that is off gives pure zeros: that is no room.
        if (!any) { ear.clear(); lines = 0; over = 0f; return 0f }
        ear.add(x, n) { line(it, known) }
        return over
    }

    private fun line(l: FloatArray, known: Boolean) {
        val last = l.size - 1
        for (b in 0..last) power[b] = exp(l[b])
        // The first moment is no measure yet: it goes in as it comes.
        val keep = if (lines < SETTLES) lines / (lines + 1f) else KEEP
        val at = just[lines % just.size]
        for (b in 0..last) {
            at[b] = (power[maxOf(0, b - 1)] + power[b] + power[minOf(last, b + 1)]) / 3
            // Evened out, but a click or a cough does not ring on after it is over.
            var top = 0f
            for (j in just) if (j[b] > top) top = j[b]
            now[b] = minOf(now[b] * keep + at[b] * (1 - keep), top)
        }
        if (++lines < SETTLES) return
        if (room.bands == null && known) return
        val floor = room.bands ?: FloatArray(l.size) { db(now[it]) }.also { room.bands = it }
        for (b in 0..last) {
            val d = db(now[b])
            floor[b] = if (d < floor[b]) floor[b] + (d - floor[b]) * DOWN else minOf(d, floor[b] + if (known) UP / 2 else UP)
            rise[b] = d - floor[b]
        }
        rise.sort()
        var sum = 0f
        for (b in l.size - TOP..last) sum += rise[b]
        // A fan that turns, or a car going by, lifts all bands alike; a soft voice lifts a few far more than the rest.
        over = sum / TOP - maxOf(0f, rise[l.size / 2] - ALIKE) * SHARED
        // The level it stays below nine tenths of the time while nobody speaks.
        if (!known) room.flicker = (room.flicker + if (over > room.flicker) LEARN * 0.9f else -LEARN * 0.1f).coerceIn(0f, MOST_FLICKER)
    }

    /** How far a voice has to rise above this room. */
    val need: Float get() = maxOf(VOICE_DB, room.flicker * FLICKERS + 0.5f)

    private fun db(p: Float) = 4.3429448f * ln(p + 1e-9f)

    companion object {
        private const val TOP = 8
        private const val KEEP = 0.88f
        /** Lines of 10 ms before it says anything. */
        private const val SETTLES = 12
        private const val DOWN = 0.05f
        private const val UP = 0.025f // 2.5 dB a second
        /** Above this it is no longer the flicker of the room itself, which stays below 2.2. */
        const val VOICE_DB = 3.5f
        /** What may be a voice, or may be nothing. */
        const val FAINT_DB = 2.8f
        private const val ALIKE = 0.8f
        private const val SHARED = 0.8f
        private const val LEARN = 0.05f
        private const val FLICKERS = 1.4f
        private const val MOST_FLICKER = 6f
    }
}

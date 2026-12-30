package com.tuc6.core.hear

import kotlin.math.log10
import kotlin.math.sqrt

/** The room's own loudness in dB ([SpeechBand]): follows it down at once and up slowly, so a voice does not lift it. */
class NoiseFloor(start: Float = Float.NaN) {
    var db = start; private set
    /** The same for each band of hearing alone ([Bands]). */
    internal var bands: FloatArray? = null
    /** How far the room's own sounds rise above their floor now and then: rain and waves do, a quiet room does not. */
    internal var flicker = 0f

    /** [ms] of sound at [level] dB went by. A microphone that is off gives pure zeros: that is no room. */
    fun add(level: Float, ms: Int) {
        if (level <= SILENCE_DB) return
        db = when {
            db.isNaN() || level < db -> level.coerceAtLeast(SILENCE_DB)
            else -> minOf(level, db + ms * RISE_PER_MS)
        }
    }

    companion object {
        private const val RISE_PER_MS = 0.0025f // 2.5 dB a second
        /** Nothing at all: 16-bit sound cannot be softer. */
        const val SILENCE_DB = -100f

        fun loudness(pcm: ShortArray, from: Int, to: Int): Float {
            var sum = 0.0
            for (i in from until to) { val v = pcm[i] / 32768.0; sum += v * v }
            val rms = sqrt(sum / maxOf(1, to - from))
            return if (rms <= 0.0) SILENCE_DB else (20 * log10(rms)).toFloat().coerceAtLeast(SILENCE_DB)
        }
    }
}

/**
 * Hears where one spoken order starts and ends, in 20 ms steps at 16 kHz. A pause to breathe does
 * not end it; a cough does not start it. [headMs]: how much of the sound came before the listening
 * began (the end of the wake name): it does not count as the order, but is kept with one said in
 * the same breath, so the first syllable is never cut. A whisper or a soft voice counts as much as
 * a loud one: only how far it rises above the room matters, measured where breath is and rumble is
 * not, and in every band of hearing by itself ([Bands]).
 */
class Endpointer(private val floor: NoiseFloor = NoiseFloor(), private val headMs: Int = 0) {
    enum class State { WAITING, SPEAKING, DONE, NOTHING }
    private val band = SpeechBand()
    private val bands = Bands(floor)
    /** The most it rose above the room in any band, falling slowly. */
    private var highest = 0f

    var state = State.WAITING; private set
    private var heardMs = 0
    private var voicedMs = 0
    private var quietMs = 0
    private var deafMs = headMs
    private var startMs = 0
    /** How loud this voice gets: a room or a TV far below it is not the voice going on. */
    var loudest = NoiseFloor.SILENCE_DB; private set
    /** How loud the room is. */
    val room: Float get() = if (floor.db.isNaN()) NoiseFloor.SILENCE_DB else floor.db
    /** The loudness of the last few steps: a whisper flickers, and so does a room. */
    private var smooth = Float.NaN
    private var recent = 0 // the last 16 steps, one bit each: voice or not
    private var faint = 0 // the same for what may have been a voice
    /** Where something was heard that may have been a voice, and where it was heard last; -1: nowhere. */
    private var maybeFrom = -1
    private var maybeTo = -1
    /**
     * Nothing was surely said, but something was there: [State.DONE] with a piece of sound that only
     * the words in it can prove right. A very soft order used to end in "I did not hear you" here.
     */
    var unsure = false; private set
    /**
     * How long a quiet ends the order, once the words so far are known: short after a whole order,
     * long after "buksan ang…". Null while only the sound is known.
     */
    @Volatile var patienceMs: Int? = null
    /** Where the order begins, in samples. */
    val from: Int get() = if (headMs > 0 && startMs <= headMs + 600) 0 else (startMs - LEAD_MS).coerceAtLeast(0) * PER_MS
    /** The quiet after the last word so far. */
    val quiet: Int get() = quietMs
    /** How long nothing was said yet. */
    val waitedMs: Int get() = if (state == State.WAITING) heardMs else 0

    /** Whoever writes the words down knows that no more are coming: the sound going on is a train, or a TV. */
    fun enough() { if (state == State.SPEAKING) state = State.DONE }

    /** TUC's own chime is about to sound: it is not a voice. */
    fun ignore(ms: Int) { deafMs = maxOf(deafMs, ms) }

    /** Hears [pcm] up to [to], in whole steps from [from]. Returns how far it got. */
    fun add(pcm: ShortArray, from: Int, to: Int): Int {
        var i = from
        while (i + STEP <= to && state != State.DONE && state != State.NOTHING) { step(band.loudness(pcm, i, i + STEP), bands.add(pcm, i, i + STEP, known = state == State.SPEAKING || deafMs > 0)); i += STEP }
        return i
    }
    fun add(pcm: ShortArray): State { add(pcm, 0, pcm.size); return state }

    private fun step(now: Float, over: Float) {
        heardMs += STEP_MS
        // A microphone that is still off is no quiet room to rise from.
        if (now <= NoiseFloor.SILENCE_DB) smooth = Float.NaN
        else smooth = if (smooth.isNaN()) now else 0.6f * smooth + 0.4f * now
        val db = if (smooth.isNaN()) now else smooth
        if (deafMs > 0) { deafMs -= STEP_MS; return }
        val base = if (floor.db.isNaN()) db else floor.db
        val loud = db > base + OVER_DB && db > LOWEST_DB
        // The room itself, a TV or someone far off must not keep an order open: they stay well below this voice.
        val soft = over > maxOf(bands.need, if (state == State.SPEAKING) highest - NEAR_DB else 0f)
        if (soft) highest = maxOf(highest - 0.02f, over)
        val voice = (loud || soft) && (state != State.SPEAKING || db > loudest - FAR_DB)
        if (voice) loudest = maxOf(loudest - 0.05f, db)
        floor.add(db, if (state == State.SPEAKING) STEP_MS / 2 else STEP_MS)
        recent = (recent shl 1 or if (voice) 1 else 0) and 0xFFFF
        faint = (faint shl 1 or if (over > Bands.FAINT_DB) 1 else 0) and 0xFFFF
        if (state == State.WAITING && Integer.bitCount(faint) >= MAYBE) { if (maybeFrom < 0) maybeFrom = heardMs; maybeTo = heardMs }
        when (state) {
            State.WAITING -> if (Integer.bitCount(recent) >= 8) { // 160 ms of voice within 320 ms
                state = State.SPEAKING; startMs = (heardMs - 16 * STEP_MS).coerceAtLeast(0); voicedMs = 160; quietMs = 0
            } else if (heardMs >= WAIT_MS) {
                unsure = maybeFrom >= 0
                state = if (unsure) State.DONE else State.NOTHING
                if (unsure) { startMs = (maybeFrom - 16 * STEP_MS).coerceAtLeast(0); quietMs = heardMs - maybeTo }
            }
            State.SPEAKING -> {
                // One loud moment alone is a click, not a word going on.
                if (voice) voicedMs += STEP_MS
                if (voice && Integer.bitCount(recent and 7) >= 2) quietMs = 0 else quietMs += STEP_MS
                // A word or two may be only the start of an order: wait a little longer after those.
                if (quietMs >= (patienceMs ?: if (voicedMs < 600) 1300 else 1000)) state = State.DONE
                if (heardMs - startMs >= LONGEST_MS) state = State.DONE
            }
            else -> Unit
        }
    }

    /** The samples of the order in everything heard: from just before the first word to just after the last. */
    fun span(total: Int): IntRange {
        val from = from.coerceAtMost(total)
        val to = ((heardMs - (quietMs - if (unsure) 700 else 300).coerceAtLeast(0)) * PER_MS).coerceIn(from, total)
        return from until to
    }

    companion object {
        const val RATE = 16_000
        private const val PER_MS = RATE / 1000
        private const val STEP_MS = 20
        const val STEP = STEP_MS * PER_MS
        private const val OVER_DB = 5f
        /** Kept from before the first sound that was surely speech: a whisper begins softly. */
        private const val LEAD_MS = 500
        /** A whisper at arm's length is about -72 dB here. */
        private const val LOWEST_DB = -80f
        private const val FAR_DB = 26f
        private const val NEAR_DB = 15f
        /** So many of 16 steps that barely rise above the room may have been a voice: a knock is shorter. */
        private const val MAYBE = 7
        const val WAIT_MS = 6_000
        const val LONGEST_MS = 25_000
    }
}

/** 16 kHz mono sound as a WAV file, a quiet voice lifted so the model hears it well. */
object Wav {
    private const val TARGET = 0.6f
    private const val MOST = 150f // a whisper at arm's length

    fun of(pcm: ShortArray, rate: Int = Endpointer.RATE): ByteArray {
        val peak = (pcm.maxOfOrNull { kotlin.math.abs(it.toInt()) } ?: 0) / 32768f
        val gain = if (peak <= 0f) 1f else (TARGET / peak).coerceIn(1f, MOST)
        val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
        for (s in pcm) b.putShort((s * gain).toInt().coerceIn(-32768, 32767).toShort())
        return b.array()
    }
}

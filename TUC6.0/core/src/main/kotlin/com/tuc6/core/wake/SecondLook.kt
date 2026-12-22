package com.tuc6.core.wake

import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.NoiseFloor
import com.tuc6.core.hear.SpeechBand
import com.tuc6.core.hear.Whisper

/**
 * Has the keyword spotter listen twice when someone starts to speak. In a quiet room the spotter
 * starts itself over every 1.6 seconds, and a name that begins in that third of a second is lost,
 * however loud (docs/wake-eval.md). So when a voice or a whisper rises above the room, this hands
 * out the sound from a little before it, for a new stream that is sure not to start over within the
 * name. By then it is also clear whether it is a whisper, which needs spellings of its own
 * ([WakeWords.whispered]). In silence it costs nothing.
 */
class SecondLook(
    /** How loud the room is, above 500 Hz. */
    val floor: NoiseFloor = NoiseFloor(),
) {
    /** Start a new stream with [sound] and go on with it while [open]. */
    class Take(val sound: FloatArray, val whisper: Boolean)

    /** The new stream is still wanted. */
    val open: Boolean get() = left > 0
    /** How far the sound rises above the room now, in dB. */
    var over = 0f; private set
    /** What was just said was quiet enough to want a soft answer, if it was a whisper. */
    val soft: Boolean get() = Whisper.wantsSoft(loudest, if (floor.db.isNaN()) smooth else floor.db)
    /** Someone speaks now, or did less than half a second ago. */
    val speaking: Boolean get() = quiet < CALM

    private val band = SpeechBand()
    private val raw = ShortArray(KEEP)
    private val lifted = FloatArray(KEEP)
    private var smooth = Float.NaN
    private var loudest = NoiseFloor.SILENCE_DB
    private var streak = 0
    private var quiet = CALM
    /** Samples since a voice began that has not been handed out yet; -1: none. */
    private var began = -1
    private var left = 0
    private var had = 0
    /** Where the last take began, counted back from now. */
    private var back = 0

    /** [n] more samples, as the microphone gave them and as [Agc] lifted them. */
    fun add(pcm: ShortArray, x: FloatArray, n: Int): Take? {
        raw.copyInto(raw, 0, n); pcm.copyInto(raw, KEEP - n, 0, n)
        lifted.copyInto(lifted, 0, n); x.copyInto(lifted, KEEP - n, 0, n)
        left -= n; back += n; had = minOf(KEEP, had + n)
        if (began >= 0) began += n
        var i = 0
        while (i + STEP <= n) { if (starts(band.loudness(pcm, i, i + STEP))) began = n - i - STEP; i += STEP }
        if (began < WAIT) return null
        val whisper = Whisper.isIn(raw, KEEP - began - Endpointer.RATE / 10, KEEP)
        back = minOf(KEEP, began + BEFORE)
        left = LIFE - began
        began = -1
        return Take(lifted.copyOfRange(KEEP - back, KEEP), whisper)
    }

    /** True when a voice begins here, after a moment of calm. */
    private fun starts(db: Float): Boolean {
        if (db <= NoiseFloor.SILENCE_DB) { smooth = Float.NaN; streak = 0; over = 0f; if (quiet < CALM) quiet++; return false } // the microphone is off
        smooth = if (smooth.isNaN()) db else 0.6f * smooth + 0.4f * db
        val room = if (floor.db.isNaN()) smooth else floor.db
        over = smooth - room
        val voice = over > OVER_DB && smooth > LOWEST_DB
        floor.add(smooth, STEP_MS)
        streak = if (voice) streak + 1 else 0
        if (streak < NEED) { if (quiet < CALM) quiet++; return false }
        val first = quiet >= CALM
        loudest = if (first) smooth else maxOf(loudest, smooth)
        quiet = 0
        return first
    }

    /** The last second was whispered. */
    fun whispering(): Boolean = Whisper.isIn(raw, KEEP - Endpointer.RATE, KEEP)

    /** The last [n] samples, or as many as there were, as the microphone gave them. */
    fun last(n: Int): ShortArray = raw.copyOfRange(KEEP - minOf(n, had), KEEP)

    /** The same moment once more, for the spellings of a voice: it was no whisper after all. */
    fun asVoice(): Take = Take(lifted.copyOfRange(KEEP - minOf(back, KEEP), KEEP), whisper = false)

    /** The name was heard: this voice needs no second look any more. */
    fun done() { left = 0; began = -1 }

    private companion object {
        const val STEP_MS = 20
        const val STEP = Endpointer.STEP
        const val OVER_DB = 6f
        const val LOWEST_DB = -82f
        const val NEED = 3 // 60 ms
        const val CALM = 20 // 400 ms
        const val BEFORE = Endpointer.RATE * 6 / 10
        const val WAIT = Endpointer.RATE * 4 / 10
        const val LIFE = Endpointer.RATE * 24 / 10
        const val KEEP = Endpointer.RATE * 36 / 10
    }
}

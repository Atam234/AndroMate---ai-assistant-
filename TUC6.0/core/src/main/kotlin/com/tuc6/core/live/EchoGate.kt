package com.tuc6.core.live

import com.tuc6.core.hear.NoiseFloor

/**
 * Keeps TUC from hearing itself. While its own voice comes out of the speaker, the microphone picks
 * that voice up, and Gemini would take it for the user, stop, and answer itself. The gate learns
 * how loud that echo is and lets only what is clearly louder through: you talking over it. With
 * nothing playing, everything passes. Frames of 40 ms.
 */
class EchoGate {
    private var echo = Float.NaN
    private var played = 0
    private var loud = 0
    private var hold = 0

    /** True when this frame ([db] loud) is for Gemini. [playing]: TUC's voice sounds now. */
    fun passes(db: Float, playing: Boolean): Boolean {
        if (!playing) { played = 0; loud = 0; hold = 0; return true }
        played++
        if (hold > 0) { hold--; if (over(db)) hold = HOLD; return true }
        if (over(db) && played > LEARN) loud++ else {
            loud = maxOf(0, loud - 1)
            // Up at once while it still learns, then slowly, so your first word does not become "the echo".
            echo = when {
                echo.isNaN() -> db
                db > echo -> if (played <= LEARN) db else echo + (db - echo) * 0.25f
                else -> echo - 0.04f
            }
        }
        if (loud < NEED) return false
        loud = 0; hold = HOLD
        return true
    }

    /** You are talking over it right now. */
    val talkedOver: Boolean get() = hold > 0

    private fun over(db: Float) = !echo.isNaN() && db > maxOf(echo + MARGIN_DB, LOWEST_DB)

    private companion object {
        const val LEARN = 8 // 320 ms
        const val NEED = 4 // 160 ms
        const val HOLD = 20 // 800 ms
        const val MARGIN_DB = 7f
        const val LOWEST_DB = -64f
    }
}

/** Is someone speaking near the microphone? Against the room's own loudness, so a quiet voice counts too. */
class VoiceSense {
    private val floor = NoiseFloor()
    private var streak = 0
    @Volatile private var quiet = MOST
    /** How loud the room is. */
    val room: Float get() = if (floor.db.isNaN()) NoiseFloor.SILENCE_DB else floor.db
    /** Speaking now, or less than half a second ago. */
    val speaking: Boolean get() = quiet < 12

    /** Hears one frame of [ms]; true on the frame where someone starts to speak. */
    fun starts(db: Float, ms: Int = 40): Boolean {
        val base = if (floor.db.isNaN()) db else floor.db
        val voice = db > base + 6f && db > -80f
        floor.add(db, ms)
        streak = if (voice) streak + 1 else 0
        val was = speaking
        if (streak >= 3) quiet = 0 else if (quiet < MOST) quiet++
        return !was && speaking
    }
    private companion object { const val MOST = 1000 }
}

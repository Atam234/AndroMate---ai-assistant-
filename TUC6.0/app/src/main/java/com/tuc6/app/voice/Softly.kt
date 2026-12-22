package com.tuc6.app.voice

import android.content.Context
import android.os.SystemClock
import com.tuc6.app.tuc

/**
 * Whoever whispers does not want the room to hear the answer. After a whispered order Jarvis speaks
 * and chimes softly, until something is said aloud or typed. Kept here because the chat, the service
 * and the camera each have a [Voice] of their own.
 */
object Softly {
    private const val HOLD_MS = 10 * 60_000L
    private const val VOLUME = 0.35f
    @Volatile private var until = 0L

    /** How the last name or order was said. */
    fun said(softly: Boolean) { until = if (softly) SystemClock.elapsedRealtime() + HOLD_MS else 0L }

    /** The last order was whispered. */
    val now: Boolean get() = until != 0L && SystemClock.elapsedRealtime() < until

    /** How loud to answer now, 0..1 of the usual. A long answer keeps it going. */
    fun volume(ctx: Context): Float {
        if (until == 0L || SystemClock.elapsedRealtime() >= until || !ctx.tuc.settings.answerSoftly) return 1f
        said(softly = true)
        return VOLUME
    }
}

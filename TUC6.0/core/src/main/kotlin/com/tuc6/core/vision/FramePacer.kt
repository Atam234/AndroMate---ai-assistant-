package com.tuc6.core.vision

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * How often and how big frames go to the model in live mode.
 *
 * - LiveKit vision demo: 1 frame/s while the user speaks, 0.3 frame/s otherwise, longest edge 1024.
 * - LiveLens (ADK): 768 px JPEG at quality 0.6, one frame per second.
 * - Gemini Live Cam: one frame per second.
 * Frames whose hash did not change are not sent at all.
 */
class FramePacer(
    private val speakingFps: Float = 1.0f,
    private val idleFps: Float = 0.3f,
    val maxEdge: Int = 1024,
    val liveEdge: Int = 768,
    val jpegQuality: Int = 60,
) {
    private var lastSentAt = Long.MIN_VALUE / 2
    private var lastHash: LongArray? = null

    /** Is it time for another picture at all? Asked before taking one, which costs something. */
    fun due(nowMs: Long, speaking: Boolean) = nowMs - lastSentAt >= (1000f / if (speaking) speakingFps else idleFps).toLong()

    /** Should the frame captured at [nowMs] with [hash] go out? */
    fun shouldSend(nowMs: Long, speaking: Boolean, hash: LongArray?): Boolean {
        val interval = (1000f / if (speaking) speakingFps else idleFps).toLong()
        if (nowMs - lastSentAt < interval) return false
        if (!FrameHash.changed(lastHash, hash) && nowMs - lastSentAt < interval * 4) return false
        lastSentAt = nowMs
        lastHash = hash
        return true
    }

    companion object {
        /** Scale [w] x [h] so the longest edge is at most [edge], keeping the aspect. */
        fun fit(w: Int, h: Int, edge: Int): Pair<Int, Int> {
            val longest = max(w, h)
            if (longest <= edge) return w to h
            val k = edge.toFloat() / longest
            return (w * k).roundToInt().coerceAtLeast(1) to (h * k).roundToInt().coerceAtLeast(1)
        }
    }
}

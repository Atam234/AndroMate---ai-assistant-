package com.tuc6.core.vision

import com.tuc6.core.llm.ProviderKind
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The size a frame is sent at. Sending it at exactly the size the model will look at means the
 * model's coordinates need no rescaling (the frame and every element share those pixels).
 */
object ImageBudget {
    /** Claude 4.7+ high-resolution tier: long edge 2576 px, 4784 visual tokens of 28x28. */
    const val CLAUDE_MAX_EDGE = 2576
    const val CLAUDE_MAX_TOKENS = 4784

    /** [sharp]: small print matters (reading a page, "look closer"). */
    fun sizeFor(kind: ProviderKind, w: Int, h: Int, live: Boolean, sharp: Boolean = false): Pair<Int, Int> = when {
        live -> FramePacer.fit(w, h, 1024) // LiveKit's size; at 768 the letters of a phone screen are gone
        kind == ProviderKind.ANTHROPIC -> claudeSize(w, h, CLAUDE_MAX_EDGE, CLAUDE_MAX_TOKENS)
        else -> FramePacer.fit(w, h, if (sharp) 2048 else 1280)
    }

    /** The largest aspect-preserving size that fits both Claude limits (rounding halves to even, as the API does). */
    fun claudeSize(width: Int, height: Int, maxEdge: Int, maxTokens: Int): Pair<Int, Int> {
        fun fits(w: Int, h: Int) = ceil(w / 28.0) * 28 <= maxEdge && ceil(h / 28.0) * 28 <= maxEdge &&
            ceil(w / 28.0) * ceil(h / 28.0) <= maxTokens
        if (fits(width, height)) return width to height
        if (height > width) return claudeSize(height, width, maxEdge, maxTokens).let { it.second to it.first }
        val aspect = width.toDouble() / height
        var lo = 1; var hi = width
        while (lo + 1 < hi) {
            val mid = (lo + hi) / 2
            if (fits(mid, max(Math.rint(mid / aspect).toInt(), 1))) lo = mid else hi = mid
        }
        return lo to max(Math.rint(lo / aspect).roundToInt(), 1)
    }
}

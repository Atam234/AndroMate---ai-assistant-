package com.tuc6.core.snap

import java.text.Normalizer

/** Word matching shared by the snapper and the fast pointer (after Nus' verify.js / fastpoint.js). */
object TextMatch {
    private val MARKS = Regex("""\p{Mn}+""")
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

    fun normalize(s: String): String =
        MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")
            .replace(NON_WORD, " ").trim()

    fun tokens(s: String): Set<String> = normalize(s).split(' ').filter { it.length > 1 || it.firstOrNull()?.isDigit() == true }.toSet()

    /** Share of the smaller token set found in the bigger one, 0..1. */
    fun overlap(a: String, b: String): Float {
        val ta = tokens(a); val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        val (small, big) = if (ta.size <= tb.size) ta to tb else tb to ta
        return small.count { it in big }.toFloat() / small.size
    }

    /**
     * How well on-screen [candidate] text answers [wanted]: 1.0 exact, 0.9 one contains the other
     * as a phrase, otherwise token overlap, lowered a little when the candidate is much longer
     * (a paragraph that merely mentions "Save" is a worse match than the "Save" button).
     */
    fun score(wanted: String, candidate: String): Float {
        val w = normalize(wanted); val c = normalize(candidate)
        if (w.isEmpty() || c.isEmpty()) return 0f
        if (w == c) return 1f
        val lengthPenalty = (w.length.toFloat() / c.length).coerceIn(0.5f, 1f)
        if (c.contains(w) || (w.contains(c) && c.length >= 3)) return 0.9f * lengthPenalty.coerceAtLeast(0.8f)
        return overlap(w, c) * 0.85f * lengthPenalty
    }
}

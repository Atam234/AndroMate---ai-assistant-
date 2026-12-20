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

    /** Share of the smaller token set found in the bigger one, 0..1; a misread letter still counts ([sameWord]). */
    fun overlap(a: String, b: String): Float {
        val ta = tokens(a); val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        val (small, big) = if (ta.size <= tb.size) ta to tb else tb to ta
        return small.count { s -> s in big || big.any { sameWord(s, it) } }.toFloat() / small.size
    }

    /**
     * The word asked for against the word read off the screen (Nus find.js): the same, the same
     * without a plural s, or a letter off in a word of five or more letters (two in nine or more),
     * which is what OCR and speech recognition get wrong.
     */
    fun sameWord(said: String, seen: String): Boolean {
        if (said == seen) return true
        val a = stem(said); val b = stem(seen)
        if (a == b && a.length >= 3) return true
        val n = minOf(said.length, seen.length)
        return n >= 5 && editWithin(said, seen, if (n >= 9) 2 else 1)
    }

    private fun stem(s: String) = if (s.length > 3) s.removeSuffix("es").removeSuffix("s") else s

    private fun editWithin(a: String, b: String, max: Int): Boolean {
        if (kotlin.math.abs(a.length - b.length) > max) return false
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length] <= max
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

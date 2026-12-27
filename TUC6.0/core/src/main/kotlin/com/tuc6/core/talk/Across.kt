package com.tuc6.core.talk

import java.text.Normalizer

/** Finding things in all the conversations there are, on the phone alone. */
object Across {
    /** One of them: [turns] are all its exchanges. */
    data class Talk(val id: Long, val title: String, val at: Long, val turns: List<Turn>)

    /**
     * What in [talks] helps with [said] ("ano ang pinag-usapan natin kahapon tungkol sa solar panel?"):
     * the exchanges that fit best, by their words and the time that is meant, in at most [room] tokens.
     */
    fun about(talks: List<Talk>, said: String, span: LongRange?, room: Int): List<Other> {
        val then = talks.map { t -> t.copy(turns = if (span == null) t.turns else t.turns.filter { it.at in span }) }.filter { it.turns.isNotEmpty() }
        val some = rank(then, said).take(3).ifEmpty { if (span != null) then.sortedByDescending { it.at }.take(4) else emptyList() }
        if (some.isEmpty()) return emptyList()
        return some.sortedBy { it.at }.map { t -> Other(t.title, t.turns.last().at, Window.recall(t.turns, said, span ?: 0..Long.MAX_VALUE, room / some.size - 24)) }.filter { it.turns.isNotEmpty() }
    }

    /** Those of [talks] that are about [what], the best first. */
    fun rank(talks: List<Talk>, what: String): List<Talk> {
        val asked = Window.topic(what)
        if (asked.isEmpty() || talks.isEmpty()) return emptyList()
        val scores = Rank(talks.map { t -> Words.of(t.title + " " + t.title + " " + t.turns.joinToString(" ") { it.user + " " + it.jarvis }) }).scores(asked)
        // Most of what they named must be in it.
        val has = talks.map { t -> val w = Words.of(t.title + " " + t.turns.joinToString(" ") { it.user + " " + it.jarvis }).toSet(); asked.distinct().count { it in w } }
        val need = (asked.distinct().size + 1) / 2
        return talks.indices.filter { has[it] >= need && scores[it] > 0 }.sortedByDescending { scores[it] }.map { talks[it] }
    }

    /** Where the words of a search stand in a text: the part of it around them, and which letters of that part they are. */
    data class Excerpt(val text: String, val match: IntRange)

    /**
     * The first place in [texts] where [query] stands, with a little before it and more after it, so
     * that it is seen at once (catchup's listing). Large and small letters and accents are alike.
     * When not all of it stands together, the text that has every word of it.
     */
    fun find(texts: Sequence<String>, query: String): Excerpt? {
        val q = fold(query.trim())
        if (q.isEmpty()) return null
        val words = q.split(Regex("\\s+"))
        var loose: Excerpt? = null
        for (t in texts) {
            val one = t.replace(Regex("\\s+"), " ")
            val low = fold(one)
            val at = low.indexOf(q)
            if (at >= 0) return excerpt(one, at, q.length)
            if (loose == null && words.size > 1 && words.all { it in low }) { val w = words.maxBy { it.length }; loose = excerpt(one, low.indexOf(w), w.length) }
        }
        return loose
    }

    private fun excerpt(t: String, at: Int, length: Int): Excerpt {
        var from = (at - LEAD).coerceAtLeast(0)
        if (from > 0) from = t.indexOf(' ', from).let { if (it in from until at) it + 1 else from }
        val to = minOf(t.length, maxOf(from + LETTERS, at + length))
        val head = if (from > 0) "…" else ""
        return Excerpt(head + t.substring(from, to) + if (to < t.length) "…" else "", (at - from + head.length).let { it until it + length })
    }

    /** One letter for each letter, so that places in it are places in [t]. */
    private fun fold(t: String): String = buildString(t.length) { for (c in t) append(if (c.code < 128) c.lowercaseChar() else (Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]).lowercaseChar()) }

    private const val LEAD = 24
    private const val LETTERS = 180
}

package com.tuc6.core.talk

/**
 * A long text made shorter on the phone, without an AI: the way of LLMLingua, less its model. First
 * the words that only fill go; then the sentences are weighed, by how much they say that the others
 * do not and by how well they fit the question, and the best stay, in their own order. Numbers, names
 * and "hindi" weigh more, and the first sentence stays: it mostly says what it is about.
 */
object Squeeze {
    /** [text] in about [budget] tokens; [about]: the question it may help with. */
    fun to(text: String, budget: Int, about: String = ""): String {
        val whole = text.trim()
        if (Tokens.of(whole) <= budget) return whole
        val thin = thin(whole)
        if (Tokens.of(thin) <= budget) return thin
        val pieces = pieces(thin, budget)
        if (pieces.size < 3) return cut(thin, budget)

        val rank = Rank(pieces.map { it.words })
        val fits = rank.scores(Words.of(about)); val best = fits.max().coerceAtLeast(1e-9)
        val says = pieces.map { p -> p.words.toSet().sumOf(rank::rare) }; val most = says.max().coerceAtLeast(1e-9)
        val worth = pieces.indices.map { i ->
            val p = pieces[i]
            var v = says[i] / most + 1.5 * fits[i] / best
            if (p.text.any { it.isDigit() }) v += 0.3
            if (NOT.containsMatchIn(p.text)) v += 0.2
            if (NAME.containsMatchIn(p.text)) v += 0.15
            if (p.line > 0 && STEP.containsMatchIn(p.text)) v += 0.2
            if (i == 0) v += 1.0 else if (i == pieces.lastIndex) v += 0.3
            v / Math.pow(p.cost.toDouble(), 0.35)
        }
        var left = budget
        val stay = pieces.indices.sortedByDescending { worth[it] }.filter { i -> (left - pieces[i].cost >= 0).also { if (it) left -= pieces[i].cost } }.sorted()
        if (stay.isEmpty()) return cut(thin, budget)
        return buildString {
            var last = -1
            for (i in stay) {
                val gap = i != last + 1
                if (isNotEmpty()) append(if (pieces[i].line != pieces[last].line) "\n" else " ")
                if (gap && last >= 0) append("… ")
                append(pieces[i].text)
                last = i
            }
            if (last != pieces.lastIndex) append(" …")
        }
    }

    /** The beginning and the end; the middle goes (what LangChain does with a history that does not fit). */
    fun cut(text: String, budget: Int): String {
        val all = Tokens.of(text)
        if (all <= budget) return text
        val letters = (text.length.toLong() * budget / all).toInt().coerceAtLeast(8)
        val head = text.take(letters * 2 / 3).let { h -> h.lastIndexOf(' ').let { if (it > h.length / 2) h.take(it) else h } }
        val tail = text.takeLast(letters / 3).let { t -> t.indexOf(' ').let { if (it in 0..t.length / 2) t.drop(it + 1) else t } }
        return "$head … $tail"
    }

    /** Without what only fills: "po", "nga", "basically", signs for bold, the same word twice. */
    fun thin(text: String): String = text.lines().joinToString("\n") { line ->
        line.replace("**", "").replace(FILL, " ").replace(TWICE, "$1").replace(Regex("[ \\t]+"), " ").replace(Regex(" ([.,!?;:])"), "$1").trim()
    }.replace(Regex("\n{2,}"), "\n").trim()

    private class Piece(val text: String, val line: Int) { val words = Words.of(text); val cost = Tokens.of(text) + 1 }

    private fun pieces(text: String, budget: Int): List<Piece> = text.lines().filter { it.isNotBlank() }.flatMapIndexed { n, line ->
        // A wall of words without a full stop is taken in stretches.
        END.split(line).filter { it.isNotBlank() }.flatMap { s -> if (Tokens.of(s) <= (budget / 2).coerceAtLeast(12)) listOf(s) else s.split(' ').chunked(18).map { it.joinToString(" ") } }.map { Piece(it.trim(), n) }
    }

    private val END = Regex("(?<=[.!?…])\\s+(?=[\\p{Lu}\\p{N}\"“•-])")
    private val FILL = Regex("(?<![\\p{L}\\p{N}'-])(?:po|ho|nga|naman|talaga|please|kindly|really|very|basically|actually|simply|quite|certainly)(?![\\p{L}\\p{N}'-])", RegexOption.IGNORE_CASE)
    private val TWICE = Regex("(?i)\\b(\\p{L}{2,})(?: \\1\\b)+")
    private val NOT = Regex("(?i)\\b(?:hindi|huwag|wag|wala|walang|ayaw|bawal|not|never|no|without|don['’]?t|can['’]?t|won['’]?t)\\b")
    private val NAME = Regex("(?<=[\\p{Ll},] )\\p{Lu}[\\p{L}]+")
    private val STEP = Regex("^(?:\\d{1,2}[.)]|[•-]) ")
}

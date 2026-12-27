package com.tuc6.core.talk

import kotlin.math.ceil
import kotlin.math.ln

/**
 * Roughly how many tokens a text costs the AI. Counting them exactly would take the model's own
 * tokenizer; letters are near enough to keep a budget (LangChain's `count_tokens_approximately`).
 * Tagalog takes more tokens for its letters than English, so it reckons with fewer letters to each.
 */
object Tokens {
    private const val LETTERS = 3.6f
    private const val OTHER = 1.5f
    /** What goes around an exchange: the names before it and the line ends. */
    const val AROUND = 6

    fun of(t: String): Int {
        if (t.isEmpty()) return 0
        var latin = 0; var other = 0
        for (c in t) if (c.code < 0x250) latin++ else other++
        return ceil(latin / LETTERS + other / OTHER).toInt()
    }
}

/** The words of a text that tell what it is about, in a form in which "palitan" and "palitang" are one. */
object Words {
    fun of(t: String): List<String> {
        val out = ArrayList<String>(t.length / 8)
        var from = -1
        for (i in 0..t.length) {
            if (i < t.length && t[i].isLetterOrDigit()) { if (from < 0) from = i; continue }
            if (from >= 0) { val w = t.substring(from, i).lowercase(); if (w !in SMALL && (w.length > 1 || w[0].isDigit())) out += stem(w); from = -1 }
        }
        return out
    }

    /** Endings that only join words ("bateryang", "panels") come off; six letters tell a word from others. */
    private fun stem(w: String): String {
        if (w.any { it.isDigit() }) return w
        val s = if (w.length > 5 && w.endsWith("ng")) w.dropLast(2) else if (w.length > 4 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w
        return s.take(6)
    }

    private val SMALL = (
        "ang ng nang mga sa si ni na ko ako ay at mo ka po ho ito yan iyan yun iyon yung iyong kay kina nga ba kong akin aking ung kung para pero naman lang din rin raw daw " +
            "kami tayo natin namin atin amin sila nila kanila kanya niya siya ikaw kayo ninyo inyo iyo may mayroon meron wala kasi dahil kaya pa rito dito diyan doon ano anong anu alin sino saan nasaan kailan paano bakit ilan " +
            "gusto gawin gawa sabihin sabi mong akong isang isa mas pag kapag noong nung oo opo hindi huwag wag " +
            "the a an is are am was were be been i my me you your we our us it its he she they them his her that this these those of in on to and or for with about from at by as if so but not no yes " +
            "do does did can could would should will what which who where when why how there here have has had please just tell say said jarvis tuc"
        ).split(' ').toSet()
}

/**
 * How well each of some texts fits a question: BM25, the ranking LLMLingua uses to choose what of a
 * long context stays, and Agent_Memory_Techniques to bring back what was said long ago. Words that
 * few of the texts have count the most.
 */
class Rank(private val texts: List<List<String>>) {
    private val counts = texts.map { t -> t.groupingBy { it }.eachCount() }
    private val average = texts.sumOf { it.size }.toDouble() / texts.size.coerceAtLeast(1)
    private val having = HashMap<String, Int>().apply { for (c in counts) for (w in c.keys) merge(w, 1, Int::plus) }

    /** How rare [w] is among them. */
    fun rare(w: String): Double { val n = having[w] ?: 0; return ln(1 + (texts.size - n + 0.5) / (n + 0.5)) }

    fun scores(asked: List<String>): List<Double> = counts.mapIndexed { i, c ->
        asked.toSet().sumOf { w ->
            val f = (c[w] ?: 0).toDouble()
            if (f == 0.0) 0.0 else rare(w) * f * (K + 1) / (f + K * (1 - B + B * texts[i].size / average.coerceAtLeast(1.0)))
        }
    }

    private companion object { const val K = 1.5; const val B = 0.75 }
}

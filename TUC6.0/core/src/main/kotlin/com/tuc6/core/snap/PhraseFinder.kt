package com.tuc6.core.snap

import com.tuc6.core.model.Frame
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.safety.Guard
import kotlin.math.ceil
import kotlin.math.max

/**
 * Find the words on the screen before asking any model (Nus find.js): "nasaan ang Mourinho video"
 * is looked for among the labels and the words the phone reads off the pixels, letter slips
 * allowed. Found: a ring goes round them at once. Not found: the question goes on to the AI as
 * always. Pure, so it is tested without a phone.
 */
object PhraseFinder {
    const val MAX_HITS = 3

    /** [complete]: every asked word is there. */
    data class Hit(val rect: Rect, val text: String, val score: Float, val element: UiElement?, val complete: Boolean = false)

    private val STOP = setOf(
        "the", "a", "an", "of", "for", "to", "in", "on", "at", "and", "or", "is", "are", "it", "its", "my", "me", "i", "by", "from", "this", "that",
        "ang", "ng", "mga", "sa", "na", "ko", "mo", "si", "ni", "yung", "iyong", "po", "nga", "lang", "ba", "dito", "doon", "akin", "aking",
    )
    /** Words that say what kind of thing it is, not which one: dropped when other words remain. */
    private val KIND = setOf(
        "button", "icon", "link", "tab", "option", "menu", "app", "video", "picture", "photo", "image", "text", "word", "words", "setting",
        "pindutan", "buton", "larawan", "salita", "pahina",
    )

    /** The words of [subject] worth looking for, or empty when there is nothing to find. */
    fun tokens(subject: String): List<String> {
        val all = TextMatch.normalize(subject).split(' ').filter { it.isNotBlank() && it !in STOP }
        val named = all.filter { it !in KIND }
        val t = (named.ifEmpty { all }).distinct()
        return if (t.isEmpty() || (t.size == 1 && t[0].length < 3)) emptyList() else t
    }

    /** How many of the asked words must be there: all of one or two, most of more. */
    fun needed(n: Int) = if (n <= 2) n else max(2, ceil(n * 0.6).toInt())

    /**
     * Up to [MAX_HITS] places on [frame] whose words answer [subject], best first. A label that
     * says only the asked words beats a paragraph that merely contains them.
     */
    fun find(subject: String, frame: Frame): List<Hit> {
        val want = tokens(subject)
        if (want.isEmpty()) return emptyList()
        val need = needed(want.size)
        val words = frame.elements.filter { it.kind == UiElement.Kind.OCR_WORD }
        val hits = frame.elements.asSequence()
            .filter { it.kind != UiElement.Kind.OCR_WORD && it.text.isNotBlank() }
            .filter { !it.password && !Guard.sensitive(it.text) }
            .mapNotNull { e -> match(want, need, e, words) }
            .sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.rect.area })
            .toList()
        val out = mutableListOf<Hit>()
        for (h in hits) {
            if (out.size >= MAX_HITS) break
            if (out.none { it.rect.contains(h.rect.center) || h.rect.contains(it.rect.center) }) out += h
        }
        // Weaker places only count when nothing as good was found.
        val best = out.firstOrNull()?.score ?: return emptyList()
        return out.filter { it.score >= best - 0.15f }
    }

    private fun match(want: List<String>, need: Int, e: UiElement, words: List<UiElement>): Hit? {
        val seen = TextMatch.normalize(e.text).split(' ').filter { it.isNotBlank() }
        if (seen.isEmpty()) return null
        val used = BooleanArray(seen.size)
        var matched = 0
        for (t in want) {
            val i = seen.indices.firstOrNull { !used[it] && TextMatch.sameWord(t, seen[it]) } ?: continue
            used[i] = true; matched++
        }
        if (matched < need) return null
        val extra = seen.size - matched
        val score = matched.toFloat() / want.size - extra * 0.02f + if (e.clickable) 0.03f else 0f
        return Hit(narrow(e, want, words), e.text, score, e, matched == want.size)
    }

    /** An OCR line with the asked words in it: ring just those words when the phone read them one by one. */
    private fun narrow(e: UiElement, want: List<String>, words: List<UiElement>): Rect {
        if (e.kind != UiElement.Kind.OCR_LINE) return e.bounds
        val inside = words.filter { e.bounds.contains(it.bounds.center) }
        val mine = inside.filter { w -> want.any { TextMatch.sameWord(it, TextMatch.normalize(w.text)) } }
        if (mine.isEmpty() || mine.size == inside.size) return e.bounds
        val x0 = mine.minOf { it.bounds.x }; val y0 = mine.minOf { it.bounds.y }
        val x1 = mine.maxOf { it.bounds.right }; val y1 = mine.maxOf { it.bounds.bottom }
        return Rect(x0, y0, x1 - x0, y1 - y0)
    }
}

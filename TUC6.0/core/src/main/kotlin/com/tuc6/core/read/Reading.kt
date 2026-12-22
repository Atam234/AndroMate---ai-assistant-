package com.tuc6.core.read

import com.tuc6.core.agent.Sentences
import com.tuc6.core.agent.Spoken
import com.tuc6.core.model.Rect
import com.tuc6.core.snap.TextMatch
import kotlin.math.abs

/**
 * One long text being read aloud, sentence by sentence, however long it is (the phone's speech
 * engine refuses more than about 4000 letters at once). It can stop, go back, and take on the
 * next page without reading again what both pages show.
 */
class Reading(parts: List<PageText.Part>) {
    /** One sentence, the paragraph it is in, and whether a Filipino voice should read it (null: like the one before). */
    data class Line(val text: String, val rect: Rect, val part: Int, val filipino: Boolean?, val paragraph: String)

    private val all = mutableListOf<Line>()
    private val seen = mutableSetOf<String>()
    private var partCount = 0
    var index = 0; private set
    val size: Int get() = all.size
    val current: Line? get() = all.getOrNull(index)
    val text: String get() = all.groupBy { it.part }.values.joinToString("\n\n") { p -> p.joinToString(" ") { it.text } }

    /** The next page's paragraphs, less what was read already. Returns how many sentences are new. */
    fun add(parts: List<PageText.Part>): Int {
        val before = all.size
        val now = parts.map { Shown(TextMatch.normalize(it.text), it.rect) }
        val repeated = repeats(now)
        for ((i, p) in parts.withIndex()) {
            if (i in repeated) continue
            val fresh = rest(p.text)
            val key = TextMatch.normalize(fresh)
            // Without a place to go by (a photo copied out), or for a whole paragraph, the words alone tell.
            if (key.isEmpty() || (key in seen && (key.length >= LONG || p.rect.w <= 0f))) continue
            val filipino = Spoken.filipino(fresh)
            val lines = lines(fresh)
            for (l in lines) all += Line(l, p.rect, partCount, filipino, p.text)
            if (lines.isNotEmpty()) partCount++
        }
        now.mapTo(seen) { it.key }
        page = now
        return all.size - before
    }

    private class Shown(val key: String, val rect: Rect)
    /** The page read last, as it was on the screen. */
    private var page: List<Shown> = emptyList()

    init { add(parts) }

    /**
     * Which of [now] were on the last page too. The whole page moves by one distance when it is
     * scrolled, and bars at its top and bottom do not move at all; the same words at another
     * distance ("50.00" on the next row) are something else, to be read.
     */
    private fun repeats(now: List<Shown>): Set<Int> {
        if (page.isEmpty() || now.isEmpty()) return emptySet()
        fun still(a: Shown?, b: Shown?) = a != null && b != null && a.key == b.key && abs(a.rect.y - b.rect.y) < NEAR && abs(a.rect.x - b.rect.x) < NEAR
        val out = mutableSetOf<Int>()
        var top = 0
        while (top < now.size && still(page.getOrNull(top), now[top])) out += top++
        var low = 0
        while (low < now.size - top && still(page.getOrNull(page.lastIndex - low), now[now.lastIndex - low])) { out += now.lastIndex - low; low++ }
        class Same(val at: Int, val up: Float, val down: Float, val weight: Int)
        val same = now.indices.filter { it !in out }.flatMap { i ->
            page.filter { it.key == now[i].key && it.key.isNotEmpty() && abs(it.rect.x - now[i].rect.x) < NEAR }
                .map { Same(i, now[i].rect.y - it.rect.y, now[i].rect.bottom - it.rect.bottom, it.key.length) }
        }
        val moved = same.maxByOrNull { m -> same.filter { abs(it.up - m.up) < NEAR }.sumOf { it.weight } }?.up ?: return out
        // A row half off the edge has only its other edge to compare.
        same.filter { abs(it.up - moved) < NEAR || abs(it.down - moved) < NEAR }.mapTo(out) { it.at }
        return out
    }

    /**
     * A paragraph the last page cut off at its edge goes on from where the reading was. It must be
     * that paragraph from its start (or from the edge) up to there; two that only end alike are two.
     */
    private fun rest(text: String): String {
        val words = text.trim().split(Regex("\\s+"))
        val plain = words.map { TextMatch.normalize(it).replace(" ", "") }
        for (old in page) {
            val was = old.key.split(' ')
            if (was.size < JOIN || plain.size < JOIN) continue
            val end = was.takeLast(JOIN)
            for (i in 0..plain.size - JOIN) {
                if (plain.subList(i, i + JOIN) != end) continue
                val pairs = (1..i).mapNotNull { k -> was.getOrNull(was.size - JOIN - k)?.let { it to plain[i - k] } }
                if (pairs.count { it.first == it.second } >= pairs.size * 0.7f) return words.drop(i + JOIN).joinToString(" ")
            }
        }
        return text
    }

    fun next(): Boolean { if (index >= all.size) return false; index++; return index < all.size }
    fun back() { index = (index - 1).coerceAtLeast(0) }

    companion object {
        private const val LONGEST = 300
        /** Words that tell where a cut paragraph goes on. */
        private const val JOIN = 6
        /** A text this long does not come twice by chance. */
        private const val LONG = 40
        /** Pixels: reading letters off a picture is never exact. */
        private const val NEAR = 12f

        /** [text] in sentences, a very long one cut at a comma or a space. */
        fun lines(text: String): List<String> = Sentences().next(text, done = true).flatMap(::short)

        private fun short(s: String): List<String> {
            val out = mutableListOf<String>()
            var rest = s
            while (rest.length > LONGEST) {
                val cut = rest.lastIndexOfAny(charArrayOf(',', ';', ':'), LONGEST).takeIf { it > LONGEST / 2 } ?: rest.lastIndexOf(' ', LONGEST).takeIf { it > 0 } ?: LONGEST
                out += rest.substring(0, cut + 1).trim()
                rest = rest.substring(cut + 1).trim()
            }
            if (rest.isNotEmpty()) out += rest
            return out
        }
    }
}

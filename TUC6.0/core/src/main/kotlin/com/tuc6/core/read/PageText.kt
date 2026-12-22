package com.tuc6.core.read

import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.TextMatch

/**
 * The text of a page the way a person reads it: paragraphs in order, without the buttons round
 * them. From the screen's own labels when the app gives them, else from the letters read off the
 * picture, put back together from lines into paragraphs and columns.
 */
object PageText {
    data class Part(val text: String, val rect: Rect)

    /** From the accessibility tree. Password fields and Android's own bars are never read. */
    fun fromNodes(elements: List<UiElement>): List<Part> {
        val nodes = elements.filter { it.kind == UiElement.Kind.NODE && !it.password && it.text.isNotBlank() && "systemui" !in it.packageName }
        val kept = mutableListOf<UiElement>()
        for (e in nodes) {
            val mine = TextMatch.normalize(e.text)
            if (mine.isEmpty()) continue
            // A row often says all of its labels once more in one line: each word is read once.
            if (kept.any { k -> k.bounds.contains(e.bounds.center) && TextMatch.normalize(k.text).contains(mine) }) continue
            kept += e
        }
        if (kept.filter { prose(it.text) }.sumOf { it.text.length } < PAGE_CHARS) return kept.map { Part(it.text.trim(), it.bounds) }
        // An article, a message, a post: from its heading to its last paragraph, without the buttons between.
        val body = kept.filter { prose(it.text) || !it.clickable }
        val first = body.indexOfFirst { prose(it.text) }
        val last = body.indexOfLast { prose(it.text) }
        val heading = body.getOrNull(first - 1)?.takeIf { it.text.split(' ').size >= 2 }
        return (listOfNotNull(heading) + body.subList(first, last + 1)).map { Part(it.text.trim(), it.bounds) }
    }

    /** From lines of letters read off the picture. */
    fun fromLines(lines: List<UiElement>): List<Part> {
        val all = lines.filter { it.kind == UiElement.Kind.OCR_LINE && it.text.isNotBlank() }
        return blocks(all, 0).map { b ->
            val text = StringBuilder()
            for (l in b) {
                if (text.endsWith("-") && l.text.first().isLowerCase()) text.setLength(text.length - 1) else if (text.isNotEmpty()) text.append(' ')
                text.append(l.text.trim())
            }
            Part(text.toString(), b.map { it.bounds }.reduce(::join))
        }
    }

    /**
     * Cuts the page at its white gaps (XY-cut) until only one paragraph's lines are left: into
     * columns where there are any, read left to right and each to its end, else at the widest gap
     * between lines, so a title comes off the columns under it before the columns are cut up.
     */
    private fun blocks(lines: List<UiElement>, depth: Int): List<List<UiElement>> {
        if (lines.size <= 1 || depth > 200) return if (lines.isEmpty()) emptyList() else listOf(lines.sortedBy { it.bounds.y })
        val h = lines.map { it.bounds.h }.sorted()[lines.size / 2]
        val columns = cut(lines, h * 1.2f, { it.x }, { it.right })
        // Names on the left and prices on the right are one table, read line by line.
        if (columns.size > 1 && columns.all { c -> c.sumOf { it.text.length } >= c.size * COLUMN_CHARS }) return columns.flatMap { blocks(it, depth + 1) }
        val byTop = lines.sortedBy { it.bounds.y }
        var bottom = byTop.first().bounds.bottom
        var widest = h * 0.75f
        var at = 0
        for (i in 1 until byTop.size) {
            val gap = byTop[i].bounds.y - bottom
            if (gap > widest) { widest = gap; at = i }
            bottom = maxOf(bottom, byTop[i].bounds.bottom)
        }
        if (at > 0) return blocks(byTop.subList(0, at), depth + 1) + blocks(byTop.subList(at, byTop.size), depth + 1)
        return listOf(rows(byTop, h).flatten())
    }

    /** Lines at the same height, left to right. */
    private fun rows(byTop: List<UiElement>, h: Float): List<List<UiElement>> {
        val out = mutableListOf<MutableList<UiElement>>()
        for (l in byTop.sortedBy { it.bounds.center.y }) {
            val row = out.lastOrNull()
            if (row != null && l.bounds.center.y - row.first().bounds.center.y < h * 0.5f) row += l else out += mutableListOf(l)
        }
        return out.map { r -> r.sortedBy { it.bounds.x } }
    }

    private fun cut(lines: List<UiElement>, gap: Float, from: (Rect) -> Float, to: (Rect) -> Float): List<List<UiElement>> {
        val out = mutableListOf<MutableList<UiElement>>()
        var end = Float.NEGATIVE_INFINITY
        for (l in lines.sortedBy { from(it.bounds) }) {
            if (out.isEmpty() || from(l.bounds) - end > gap) out += mutableListOf<UiElement>()
            out.last() += l
            end = maxOf(end, to(l.bounds))
        }
        return out
    }

    private fun join(a: Rect, b: Rect): Rect {
        val x = minOf(a.x, b.x); val y = minOf(a.y, b.y)
        return Rect(x, y, maxOf(a.right, b.right) - x, maxOf(a.bottom, b.bottom) - y)
    }

    private fun prose(t: String) = t.trim().split(Regex("\\s+")).size.let { it >= 7 || (it >= 4 && t.trimEnd().last() in ".!?…") }

    /** The letters were hardly readable (blurred, handwriting): better let the AI read the picture. */
    fun poor(lines: List<UiElement>, sure: Float = 0.55f): Boolean {
        val l = lines.filter { it.kind == UiElement.Kind.OCR_LINE }
        val letters = l.sumOf { e -> e.text.count { it.isLetterOrDigit() } }
        if (letters < 12) return true
        return l.sumOf { (it.confidence * it.text.length).toDouble() } / l.sumOf { it.text.length } < sure
    }

    /** Text the AI copied out: its paragraphs, which have no place of their own on the picture. */
    fun fromText(text: String, whole: Rect): List<Part> =
        text.split(Regex("\\n\\s*\\n")).map { it.replace(Regex("\\s*\\n\\s*"), " ").trim() }.filter { it.isNotEmpty() }.map { Part(it, whole) }

    /** Fewer letters of real paragraphs than this: a menu or a home screen, read label by label. */
    private const val PAGE_CHARS = 120
    /** Shorter lines than this on average are not a column of text. */
    private const val COLUMN_CHARS = 10
}

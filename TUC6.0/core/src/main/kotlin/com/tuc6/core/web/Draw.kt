package com.tuc6.core.web

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * Pictures nobody has put on the web, or that could not be found: the AI draws them as simple line
 * art (SVG, only text, so it costs no more than a long answer), TUC paints them and points at what
 * matters. The place of each thing comes from the one who drew it, so the arrows are exact.
 */
object Draw {
    /** Drawing [n] explains [words]. */
    data class Ask(val n: Int, val words: String, val scene: String, val spots: List<Spot>)

    fun system(language: String) = "You draw teaching pictures as SVG for a phone app: clear, correct and simple, like the drawings in a good manual. For each picture asked for, reply with exactly this and nothing else:\n" +
        "=== number\n<svg viewBox=\"0 0 400 300\"> … </svg>\nmark X Y WIDTH HEIGHT = words\n\n" +
        "The picture:\n" +
        "- It shows the thing itself, large, filling the 400 by 300: for a website or app the part of the phone screen that matters, with its title, boxes and buttons where they really are and the names they really have; for something done by hand the objects, the hands as simple shapes and the way they move; for how something works its parts, cut open if need be, and the flow between them. What changes from one picture to the next should be easy to see.\n" +
        "- First a background: <rect width=\"400\" height=\"300\" fill=\"#07121f\"/>. Lines in #00e5ff or #7fdfff, 2 to 3 wide, rounded; areas in quiet dark blues (#0d2436, #143a52) or in the thing's true colours when they help to know it; what the picture is about in #ffb300; writing in #ffffff.\n" +
        "- 10 to 40 shapes. Only these: g, rect, circle, ellipse, line, polyline, polygon, path, text, tspan, linearGradient, radialGradient, stop, defs. No style element, no image, no script, no filter, no link.\n" +
        "- Writing inside only where the real thing has it, or for a short name of a part, in $language except for the names of buttons and menus; font-family sans-serif, at least 14 high, and wholly inside its box and the picture.\n" +
        "- No arrows that point things out, no numbers of steps, no title over it: the app adds those.\n" +
        "The marks: one line for each thing listed (or, when none is listed, for the one or two things to look at): the box around it, in the same 400 by 300 units, tight, exactly where you drew it, then = and what to say about it in $language, at most six words."

    fun user(goal: String, asks: List<Ask>) = buildString {
        append("The lesson: ").append(goal.take(300)).append("\n\nDraw ").append(if (asks.size == 1) "this picture" else "these ${asks.size} pictures").append(":\n")
        for (a in asks) {
            append("\n=== ").append(a.n).append("\nIt explains: ").append(a.words.ifBlank { a.scene }.take(400)).append('\n')
            if (a.scene.isNotBlank()) append("To be seen: ").append(a.scene.take(300)).append('\n')
            for (s in a.spots) append("Mark: ").append(s.what).append(if (s.say.isBlank()) "" else " = " + s.say).append('\n')
        }
    }

    private val PIECE = Regex("===\\s*(\\d{1,2})[^\\n]*\\n([\\s\\S]*?)(?====\\s*\\d|$)")
    private val SVG = Regex("<svg\\b[\\s\\S]*?</svg>", RegexOption.IGNORE_CASE)
    private val MARK = Regex("(?im)^\\s*[-*]?\\s*mark:?\\s+([\\d.]+)[ ,]+([\\d.]+)[ ,]+([\\d.]+)[ ,]+([\\d.]+)\\s*[=:]\\s*(.+)$")

    /** The drawings in [reply] that are finished, by number. While it is still [coming] the last one waits for its marks. */
    fun read(reply: String, coming: Boolean = false): Map<Int, Card> {
        val out = LinkedHashMap<Int, Card>()
        val pieces = PIECE.findAll(reply).toList()
        for ((i, p) in pieces.withIndex()) {
            if (coming && i == pieces.lastIndex) break
            val body = p.groupValues[2]
            val raw = SVG.find(body) ?: continue
            val (svg, w, h) = clean(raw.value) ?: continue
            val spots = MARK.findAll(body.substring(raw.range.last + 1)).take(4).mapNotNull { m ->
                val (x, y, mw, mh) = m.destructured.toList().take(4).map { it.toFloatOrNull() ?: return@mapNotNull null }
                val l = (x / w).coerceIn(0f, 1f); val t = (y / h).coerceIn(0f, 1f)
                val r = ((x + mw) / w).coerceIn(0f, 1f); val b = ((y + mh) / h).coerceIn(0f, 1f)
                val say = m.groupValues[5].replace("**", "").trim().trim('"').take(70)
                if (r - l < 0.005f || b - t < 0.005f || r - l > 0.97f && b - t > 0.97f) null else Spot(say, say, l, t, r - l, b - t)
            }.toList()
            out[p.groupValues[1].toInt()] = Card(Pic("drawn:" + Integer.toHexString(svg.hashCode()), w = w.toInt(), h = h.toInt(), svg = svg), spots, Card.State.DONE)
        }
        return out
    }

    private val SHAPES = setOf("rect", "circle", "ellipse", "line", "polyline", "polygon", "path", "text")
    private val KNOWN = SHAPES + setOf("svg", "g", "defs", "tspan", "lineargradient", "radialgradient", "stop", "clippath")
    private const val LONGEST = 24_000

    /** Only shapes, colours and words are left of it: nothing that loads, runs or points elsewhere. With its width and height; null when it is no picture. */
    fun clean(raw: String): Triple<String, Float, Float>? {
        if (raw.length > LONGEST) return null
        val svg = runCatching { Jsoup.parse(raw, "", Parser.xmlParser()) }.getOrNull()?.children()?.firstOrNull { it.normalName() == "svg" } ?: return null
        for (e in svg.getAllElements().toList()) {
            if (e.normalName() !in KNOWN) { e.remove(); continue }
            for (a in e.attributes().toList()) {
                val k = a.key.lowercase(); val v = a.value.lowercase()
                val elsewhere = ("url(" in v && !Regex("url\\(\\s*['\"]?#").containsMatchIn(v)) || "javascript" in v || "import" in v
                if (k.startsWith("on") || k.endsWith("href") && !v.startsWith("#") || elsewhere || k == "class") e.removeAttr(a.key)
            }
        }
        if (svg.getAllElements().count { it.normalName() in SHAPES } < 3) return null
        val box = svg.attr("viewBox").ifBlank { svg.attr("viewbox") }.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
        val w = box.getOrNull(2) ?: number(svg, "width") ?: 400f
        val h = box.getOrNull(3) ?: number(svg, "height") ?: 300f
        if (w < 20 || h < 20 || w / h > 4 || h / w > 4 || box.size == 4 && (box[0] != 0f || box[1] != 0f)) return null
        svg.removeAttr("viewbox"); svg.attr("viewBox", "0 0 ${w.toInt()} ${h.toInt()}")
        svg.attr("width", "${w.toInt()}"); svg.attr("height", "${h.toInt()}"); svg.attr("xmlns", "http://www.w3.org/2000/svg")
        svg.ownerDocument()?.outputSettings()?.prettyPrint(false)
        return Triple(svg.outerHtml(), w, h)
    }
    private fun number(e: Element, a: String) = Regex("^[\\d.]+").find(e.attr(a))?.value?.toFloatOrNull()
}

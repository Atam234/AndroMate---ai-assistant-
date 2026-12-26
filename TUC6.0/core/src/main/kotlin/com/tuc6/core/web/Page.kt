package com.tuc6.core.web

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** A picture that may go with an answer: where it is, a small copy of it, the page it is on, and the words that go with it. */
@Serializable
data class Pic(val url: String, val thumb: String = "", val page: String = "", val title: String = "", val near: String = "", val w: Int = 0, val h: Int = 0,
    /** Drawn for this answer ([Draw]) and nowhere on the web: the drawing itself. */
    val svg: String = "",
)

/** One page of the web, down to what there is to read: headings, paragraphs, steps and pictures, in their order. */
data class Page(val url: String, val title: String, val parts: List<Part>) {
    enum class Kind { HEAD, TEXT, STEP, PICTURE }
    data class Part(val kind: Kind, val text: String, val pic: Pic? = null)

    val host: String get() = Address.host(url)
    val letters: Int get() = parts.sumOf { if (it.kind == Kind.PICTURE) 0 else it.text.length }

    /**
     * The sections that speak about [words], as much as fits in [budget] letters, in the page's own
     * order. [steps]: numbered steps are what is wanted.
     */
    fun excerpt(words: Set<String>, budget: Int, steps: Boolean): List<Part> {
        if (letters <= budget) return parts
        val sections = mutableListOf(mutableListOf<Part>())
        for (p in parts) { if (p.kind == Kind.HEAD && sections.last().any { it.kind != Kind.HEAD }) sections += mutableListOf<Part>(); sections.last() += p }
        fun score(i: Int): Float {
            val s = sections[i]
            val body = s.joinToString(" ") { it.text }.lowercase()
            val head = s.filter { it.kind == Kind.HEAD }.joinToString(" ") { it.text }.lowercase()
            return words.sumOf { w -> (if (w in head) 3 else 0) + (if (w in body) 1 else 0) }.toFloat() + (if (steps && s.count { it.kind == Kind.STEP } >= 2) 2.5f else 0f) - i * 0.05f
        }
        var left = budget
        val taken = mutableMapOf<Int, List<Part>>()
        for (i in sections.indices.sortedByDescending(::score)) {
            if (left < 200) break
            val some = mutableListOf<Part>()
            for (p in sections[i]) {
                if (p.kind == Kind.PICTURE) { some += p; continue }
                if (left <= 0) break
                some += if (p.text.length <= left) p else p.copy(text = p.text.take(left) + "…")
                left -= p.text.length
            }
            taken[i] = some
        }
        return taken.toSortedMap().values.flatten()
    }
}

/**
 * Web page in, [Page] out: the main text without menus, notices, comments and adverts (as Mozilla's
 * Readability does it for Vane), keeping what a how-to lives on: which step a sentence is, and which
 * picture stands beside it.
 */
object PageReader {
    private const val JUNK = "script,style,noscript,template,svg,iframe,object,nav,footer,aside,dialog,select,button,input,textarea,[role=navigation],[role=banner],[role=contentinfo],[role=dialog],[role=search],[aria-hidden=true],[hidden]"
    private val JUNK_NAME = Regex("(?:^|[\\s_-])(?:cookies?|consent|newsletter|subscribe|sidebar|breadcrumbs?|share|sharing|social|comments?|related|recommended|recirc|promo|advert\\w*|ads?|popup|modal|menu|toc|skip-link|feedback|rating)(?:$|[\\s_-])", RegexOption.IGNORE_CASE)
    private val UNSEEN = Regex("display\\s*:\\s*none|visibility\\s*:\\s*hidden|font-size\\s*:\\s*0", RegexOption.IGNORE_CASE)
    private const val MAIN = "main,article,[role=main],#content,#main,#main-content,#bodycontents,.content,.article,.article-body,.post,.post-content,.entry-content,.markdown-body"
    private val INLINE = setOf("a", "b", "strong", "i", "em", "u", "span", "code", "kbd", "small", "sub", "sup", "mark", "abbr", "font", "label", "q", "cite", "time", "s", "del", "ins", "var", "samp", "bdi", "picture", "wbr")
    private val NOT_A_PICTURE = Regex("\\.(?:svg|gif|ico)(?:$|[?#])|(?:^|[/_.-])(?:logos?|icons?|avatars?|sprites?|pixel|badges?|emojis?|spacer|blank|placeholder|gravatar|favicon|ads?|banner|author|profile)(?:[/_.-]|$)", RegexOption.IGNORE_CASE)
    private const val MIN_SIDE = 120

    fun read(html: String, url: String): Page? {
        val doc = runCatching { Jsoup.parse(html, url) }.getOrNull() ?: return null
        val title = (doc.selectFirst("meta[property=og:title]")?.attr("content")?.ifBlank { null } ?: doc.title()).squeeze().take(160)
        doc.select(JUNK).remove()
        val body = doc.body()
        val all = body.text().length.coerceAtLeast(1)
        for (e in body.select("[class],[id],[style]").toList()) {
            if (e.parent() == null || e.tagName() in setOf("body", "main", "article")) continue
            if (UNSEEN.containsMatchIn(e.attr("style")) || JUNK_NAME.containsMatchIn(e.className() + " " + e.id()) && e.text().length * 2 < all) e.remove()
        }
        val boxes = body.select(MAIN).map { it to worth(it) }
        val best = boxes.maxOfOrNull { it.second } ?: 0
        // The tightest box that still holds most of the text.
        val main = if (best < 250) body else boxes.filter { it.second >= best * 0.7 }.minBy { it.first.text().length }.first
        val parts = Walk(url).run(main).ifEmpty { Walk(url).run(body) }
        return Page(url, title, parts).takeIf { it.letters >= 80 }
    }

    /** Text that is not links: menus are all links. */
    private fun worth(e: Element) = e.text().length - e.select("a").sumOf { it.text().length }

    private class Walk(private val url: String) {
        private val out = mutableListOf<Page.Part>()
        private val line = StringBuilder()
        private var kind = Page.Kind.TEXT
        /** "3. ", put before the first words of a list item. */
        private var mark = ""
        private var last = ""

        fun run(e: Element): List<Page.Part> { e.childNodes().forEach(::visit); flush(); return out }

        private fun visit(n: Node) {
            if (out.size >= MOST) return
            if (n is TextNode) { line.append(n.text()); return }
            val e = n as? Element ?: return
            when (val tag = e.tagName()) {
                "br" -> flush()
                "img" -> picture(e)
                "figcaption" -> if (e.parent()?.selectFirst("img") == null) e.childNodes().forEach(::visit) // else it goes with its picture
                "b", "strong", "kbd" -> { // names of buttons and menus are mostly in bold
                    val t = e.text().squeeze()
                    if (t.isNotEmpty() && t.length <= 60 && e.selectFirst("img") == null) line.append(" **").append(t).append("** ") else e.childNodes().forEach(::visit)
                }
                "tr" -> { flush(); val cells = e.select("th,td").map { it.text().squeeze() }.filter { it.isNotEmpty() }; if (cells.isNotEmpty()) out += Page.Part(Page.Kind.TEXT, cells.joinToString(" | ").take(400)); e.select("img").forEach(::picture) }
                in INLINE -> e.childNodes().forEach(::visit)
                else -> {
                    flush()
                    val before = kind
                    val h = tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6'
                    kind = if (h) Page.Kind.HEAD else if (tag == "li" && e.parent()?.tagName() == "ol") Page.Kind.STEP else kind
                    if (tag == "li") mark = if (kind == Page.Kind.STEP) "${number(e)}. " else "- "
                    e.childNodes().forEach(::visit)
                    flush()
                    kind = before
                    if (tag == "li") mark = ""
                }
            }
        }

        private fun number(li: Element): Int {
            val first = li.parent()?.attr("start")?.toIntOrNull() ?: 1
            return li.attr("value").toIntOrNull() ?: (first + (li.parent()?.children()?.filter { it.tagName() == "li" }?.indexOf(li) ?: 0))
        }

        private fun flush() {
            val t = line.toString().squeeze().replace("** **", " ").replace(Regex("\\*\\* (?=[.,;:!?)])"), "**")
            line.clear()
            if (t.none { it.isLetterOrDigit() } || t == last || kind == Page.Kind.STEP && t.all { it.isDigit() || it == '.' }) return // "1" beside step 1
            out += Page.Part(kind, (mark + t).take(1_500))
            mark = ""; last = t
        }

        private fun picture(e: Element) {
            val src = SOURCES.map { e.absUrl(it) }.firstOrNull { it.startsWith("http") } ?: widest(e.attr("srcset").ifBlank { e.attr("data-srcset") }, e) ?: return
            val at = Address.safe(src) ?: return
            val w = side(e, "width"); val h = side(e, "height")
            val name = at.substringAfter("://").substringAfter('/').substringBefore('?')
            if (w in 1 until MIN_SIDE || h in 1 until MIN_SIDE * 2 / 3 || NOT_A_PICTURE.containsMatchIn("/$name") || out.any { it.pic?.url == at }) return
            val words = (e.parents().firstOrNull { it.tagName() == "figure" }?.selectFirst("figcaption")?.text().orEmpty().ifBlank { e.attr("alt") }).squeeze().take(140)
            val step = line.toString().squeeze().ifEmpty { out.lastOrNull { it.kind != Page.Kind.PICTURE }?.text.orEmpty() }
            flush()
            out += Page.Part(Page.Kind.PICTURE, words, Pic(at, page = url, title = words, near = step.replace(Regex("\\*\\* (?=[.,;:!?)])"), "**").take(160), w = w, h = h))
        }

        private fun side(e: Element, name: String) = e.attr(name).trim().removeSuffix("px").toFloatOrNull()?.toInt() ?: 0

        /** Of the sizes a page offers, the widest one a phone can show. */
        private fun widest(set: String, e: Element): String? = set.split(Regex(",\\s+")).mapNotNull { s ->
            val p = s.trim().split(Regex("\\s+")); val u = p[0].ifBlank { return@mapNotNull null }
            (p.getOrNull(1)?.dropLast(1)?.toFloatOrNull() ?: 0f) to org.jsoup.internal.StringUtil.resolve(e.baseUri(), u)
        }.let { all -> (all.filter { it.first <= 1600 }.maxByOrNull { it.first } ?: all.minByOrNull { it.first })?.second?.takeIf { it.startsWith("http") } }
    }

    private val SOURCES = listOf("data-src", "data-lazy-src", "data-original", "data-hi-res-src", "src")
    private const val MOST = 900
    private fun String.squeeze() = replace(Regex("[\\s\\u00a0\\u200b]+"), " ").trim()
}

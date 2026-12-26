package com.tuc6.core.web

import com.tuc6.core.llm.JsonTools
import kotlinx.serialization.Serializable

/** Where something in an answer was read. [name]: the paper, when the address is not its own (Google News). */
@Serializable
data class Source(val title: String, val url: String, val name: String = "") {
    val host: String get() = Address.host(url)
    val by: String get() = name.ifBlank { host }
}

/** Something to be done on a website or in an app, and how, as an answer in the chat explained it: enough to be led through it on the screen. */
@Serializable
data class Plan(val goal: String, val steps: String = "", val url: String = "", val app: String = "") {
    /** "github.com", "Canva" or "". */
    val place: String get() = app.ifBlank { Address.host(url) }
}

/** What an answer has besides its words. */
@Serializable
data class Extras(
    val pics: List<Pic> = emptyList(), val sources: List<Source> = emptyList(), val plan: Plan? = null,
    /** Its pictures teach ([Lesson]): each stands by itself under the words it explains, as [cards], in the order of the text. */
    val lesson: Boolean = false, val cards: List<Card> = emptyList(),
) {
    val empty get() = pics.isEmpty() && sources.isEmpty() && plan == null
    /** The picture at place [i] of the text, where [want] is what it asks for: what is known of it so far. */
    fun card(i: Int, want: Lesson.Want): Card = cards.getOrNull(i) ?: pics.getOrNull(want.pic)?.let { Card(it, state = Card.State.WAIT) } ?: Card()
    /** Those there is something to see on. */
    val shown get() = cards.filter { it.there && it.state != Card.State.NONE }
    fun settled() = if (cards.all { it.settled() === it }) this else copy(cards = cards.map { it.settled() })
    fun encode(): String = JsonTools.json.encodeToString(serializer(), this)
    companion object { fun decode(s: String): Extras = runCatching { JsonTools.json.decodeFromString(serializer(), s) }.getOrDefault(Extras()) }
}

/**
 * An answer with pictures in it, as morphic and Vane show them: the model writes `[[pic 2]]` where
 * picture 2 belongs (and what to point at on it, see [Lesson]), `[1]` after what source 1 said, and
 * at the end where the thing is done.
 */
object Rich {
    sealed class Part {
        data class Words(val text: String) : Part()
        /** Pictures side by side, by their number from 0. */
        data class Pictures(val which: List<Int>) : Part()
        /** The picture of a lesson at place [i], for [want]. */
        data class Shown(val i: Int, val want: Lesson.Want) : Part()
    }

    private val TAG = Regex("\\[\\[\\s*(pics?|pictures?|draw|open|app)\\b[\\s:]*([^\\]]*)]]", RegexOption.IGNORE_CASE)
    private val PICS = Regex("[ \\t]*\\[\\[\\s*(?:pics?|pictures?)\\b[\\s:]*([^\\]]*)]][ \\t]*", RegexOption.IGNORE_CASE)
    private val PLACE = Regex("[ \\t]*\\[\\[\\s*(?:open|app)\\b[^\\]]*]][ \\t]*\\n?", RegexOption.IGNORE_CASE)
    private val CITE = Regex("\\s?\\[(\\d{1,2}(?:\\s*,\\s*\\d{1,2})*)](?!\\()")
    /** A tag, or a source, that is still being written. */
    private val OPEN = Regex("\\[(?:\\[[^\\]]*]?|\\d{0,2}(?:,\\s*\\d{0,2})*)?$")

    /** The words so far, without a tag that is still being written and without where to go. */
    fun shown(soFar: String): String = PLACE.replace(OPEN.replace(soFar, ""), "").trimEnd()

    /** The words and the pictures between them; of [count] pictures each is shown once. */
    fun parts(text: String, count: Int, lesson: Boolean = false): List<Part> {
        val out = mutableListOf<Part>()
        if (lesson) {
            var at = 0
            Lesson.wants(text, count).forEachIndexed { i, w ->
                if (w.at.first >= at) { text.substring(at, w.at.first).trim('\n', ' ').takeIf { it.isNotEmpty() }?.let { out += Part.Words(it) }; at = w.at.last + 1 }
                out += Part.Shown(i, w)
            }
            text.substring(at).trim('\n', ' ').takeIf { it.isNotEmpty() }?.let { out += Part.Words(it) }
            return out
        }
        val used = mutableSetOf<Int>()
        fun words(s: String) { val t = s.trim('\n', ' '); if (t.isNotEmpty()) out += Part.Words(t) }
        fun pictures(list: String) {
            val new = Regex("\\d+").findAll(list).map { it.value.toInt() - 1 }.filter { it in 0 until count && used.add(it) }.toList()
            if (new.isEmpty()) return
            val before = out.lastOrNull() as? Part.Pictures
            if (before != null) out[out.lastIndex] = Part.Pictures(before.which + new) else out += Part.Pictures(new)
        }
        var at = 0
        for (m in PICS.findAll(text)) { words(text.substring(at, m.range.first)); pictures(m.groupValues[1]); at = m.range.last + 1 }
        words(text.substring(at))
        return out
    }

    /** Only the words: for the voice, and for what the AI is told was said before. */
    fun plain(text: String): String = CITE.replace(TAG.replace(text, ""), "").replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()

    /** The numbers of the sources the answer names. */
    fun cited(text: String): Set<Int> = CITE.findAll(TAG.replace(text, "")).flatMap { m -> Regex("\\d+").findAll(m.groupValues[1]).map { it.value.toInt() } }.toSet()

    private fun tag(text: String, name: String) = TAG.findAll(text).lastOrNull { it.groupValues[1].equals(name, ignoreCase = true) }?.groupValues?.get(2)?.trim()?.trim('"', '<', '>').orEmpty()

    /**
     * Where the answer says it is done. A website only when it is one that was found or that was
     * named by the person ([said]): the model must not send anyone to an address it made up.
     */
    fun plan(goal: String, said: String, text: String, found: List<Hit>): Plan {
        val steps = plain(text)
        val app = tag(text, "app").take(40)
        val url = tag(text, "open").let { t -> Address.safe(if ("://" in t) t else "https://$t") }?.takeIf { u ->
            val site = Address.site(Address.host(u))
            val name = site.substringBefore('.')
            found.any { Address.site(Address.host(it.link)) == site } || name.length >= 3 && Regex("[^a-z0-9]").replace("$goal $said".lowercase(), "").contains(name.replace("-", ""))
        }.orEmpty()
        return Plan(goal, steps, url, app)
    }
}

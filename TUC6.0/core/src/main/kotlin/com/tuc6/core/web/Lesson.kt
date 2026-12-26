package com.tuc6.core.web

import kotlinx.serialization.Serializable

/**
 * Something on a picture that is pointed at: [what] it is, the few words the arrow says ([say]), and
 * where it is, in parts of the picture (0 to 1). While that is not known [w] is 0 and nothing is drawn.
 */
@Serializable
data class Spot(val what: String, val say: String = "", val x: Float = 0f, val y: Float = 0f, val w: Float = 0f, val h: Float = 0f) {
    val placed get() = w > 0f && h > 0f
    val words get() = say.ifBlank { what }
}

/** One picture of an answer, with what is pointed at on it. */
@Serializable
data class Card(val pic: Pic = Pic(""), val spots: List<Spot> = emptyList(), val state: State = State.WAIT) {
    /** WAIT: a picture is being looked for; DRAWING: none was found, so it is being drawn; NONE: there is nothing to show. */
    enum class State { WAIT, DRAWING, DONE, NONE }
    val there get() = pic.url.isNotBlank()
    val drawn get() = pic.svg.isNotBlank()
    /** As it stays when nobody is working on it any more. */
    fun settled() = if (state == State.DONE || state == State.NONE) this else copy(state = if (there) State.DONE else State.NONE)
}

/**
 * An answer that teaches with pictures: every step, part or point has its own explanation, and right
 * under it a picture with arrows on it. The model writes, after the words that explain it,
 *
 *     [[pic 4 | Sign up button = Dito pumindot | email box = Dito ang email]]
 *
 * for picture 4 of the sheet and what to point at on it, or, when no picture shows it,
 *
 *     [[draw | GitHub sign-up page with an email box | email box = Dito ang email]]
 *
 * and the phone looks for such a picture, or has it drawn ([Aim], [Draw]).
 */
object Lesson {
    /** [at]: the place of the tag in the text; [pic]: from 0, -1 when it is yet to be found; [scene]: what is to be seen; [words]: the explanation it goes with. */
    data class Want(val at: IntRange, val pic: Int, val scene: String, val spots: List<Spot>, val words: String)

    /** More would keep the AI, and the person, busy for too long. */
    const val MOST_DRAWN = 10
    private const val MOST_SPOTS = 4

    private val TAG = Regex("\\[\\[\\s*(pics?|pictures?|draw)\\b[\\s:#]*([^\\]|]*)((?:\\|[^\\]]*)?)]]", RegexOption.IGNORE_CASE)
    private val ITEM = Regex("^\\s*(?:\\*\\*)?\\d{1,2}[.)]\\s")
    private val POINT = Regex("^\\s*[-*•]\\s")
    private val GO = Regex("^\\s*\\[\\[\\s*(?:open|app)\\b", RegexOption.IGNORE_CASE)

    fun has(text: String) = TAG.containsMatchIn(text)

    /** Every picture [text] asks for, in order; of [count] pictures on the sheet. */
    fun wants(text: String, count: Int): List<Want> {
        val out = mutableListOf<Want>()
        var from = 0
        for (m in TAG.findAll(text)) {
            val words = explains(text.substring(from, m.range.first))
            val rest = m.groupValues[3].split('|').map { it.trim() }.filter { it.isNotEmpty() }
            if (m.groupValues[1].equals("draw", ignoreCase = true)) {
                // The first part says what is to be seen, unless it already is something to point at.
                val scene = m.groupValues[2].trim().ifBlank { rest.firstOrNull()?.takeIf { '=' !in it }.orEmpty() }
                out += Want(m.range, -1, scene, spots(rest.filter { it != scene }), words)
            } else {
                val all = Regex("\\d+").findAll(m.groupValues[2]).map { it.value.toInt() - 1 }.distinct().toList()
                val there = all.filter { it in 0 until count }
                when {
                    // Several with nothing to point at: each is one of its own.
                    there.size > 1 && rest.isEmpty() -> there.forEach { out += Want(m.range, it, "", emptyList(), words) }
                    there.isNotEmpty() -> out += Want(m.range, there[0], "", spots(rest), words)
                    // A number that is not on the sheet: what it should show is known all the same.
                    else -> out += Want(m.range, -1, "", spots(rest), words)
                }
            }
            from = m.range.last + 1
        }
        return out
    }

    private fun spots(parts: List<String>) = parts.take(MOST_SPOTS).map { p ->
        fun tidy(s: String) = s.replace("**", "").trim().trim('"', '\u201c', '\u201d').trim()
        Spot(tidy(p.substringBefore('=')).take(120), if ('=' in p) tidy(p.substringAfter('=')).take(70) else "")
    }.filter { it.what.isNotEmpty() }

    /** Of what stands before a picture: the step, point or paragraph it goes with, as plain words. */
    private fun explains(before: String): String {
        val lines = before.trim().lines().dropLastWhile { it.isBlank() }
        if (lines.isEmpty()) return ""
        val from = lines.indices.lastOrNull { ITEM.containsMatchIn(lines[it]) || POINT.containsMatchIn(lines[it]) }
            ?: ((lines.indices.lastOrNull { lines[it].isBlank() } ?: -1) + 1)
        return Rich.plain(lines.drop(from).joinToString("\n")).replace("**", "").replace(Regex("^\\s*[-*•]\\s+"), "").trim()
    }

    /** No step without a picture: a numbered one the model left bare gets one drawn after its own words. */
    fun complete(text: String): String {
        val lines = text.lines()
        val starts = lines.indices.filter { ITEM.containsMatchIn(lines[it]) }
        if (starts.isEmpty()) return text
        val out = lines.toMutableList()
        var room = MOST_DRAWN - TAG.findAll(text).count { it.groupValues[1].equals("draw", ignoreCase = true) }
        val missing = starts.mapIndexedNotNull { i, s ->
            val next = starts.getOrNull(i + 1) ?: lines.size
            // The last one ends where a new paragraph begins, or where it is said where to go.
            var end = s + 1
            while (end < next && !GO.containsMatchIn(lines[end]) && !(i == starts.lastIndex && lines[end - 1].isBlank() && lines[end].isNotBlank() && !TAG.containsMatchIn(lines[end]) && !lines[end].startsWith(" "))) end++
            while (end > s + 1 && lines[end - 1].isBlank()) end--
            end.takeIf { (s until minOf(next, lines.size)).none { TAG.containsMatchIn(lines[it]) } }
        }
        for (at in missing.take(maxOf(room, 0)).reversed()) { out.add(at, "[[draw]]"); room-- }
        return out.joinToString("\n")
    }

    /** What to type to find a picture of [w], the short name first: search engines understand a few words, not a whole description. */
    fun search(w: Want): List<String> {
        val name = w.scene.substringBefore(':', "").trim().takeIf { it.isNotBlank() && it.split(Regex("\\s+")).size <= 6 }
        val all = (if (name == null) w.scene.ifBlank { w.words } else w.scene.substringAfter(':')).replace(Regex("[^\\p{L}\\p{N}\\s'.-]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() && it.lowercase() !in LINKING }
        return listOfNotNull(name, all.take(5).joinToString(" ").ifBlank { null }).distinctBy { it.lowercase() }
    }
    private val LINKING = setOf("a", "an", "the", "of", "in", "on", "at", "is", "are", "with", "and", "to", "its", "that", "being", "showing", "from", "by", "for", "into")
}

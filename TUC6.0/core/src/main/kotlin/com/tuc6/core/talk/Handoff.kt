package com.tuc6.core.talk

import com.tuc6.core.safety.Guard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A conversation handed over to a new one, or to another assistant: a dated page with its notes and
 * the last words as they were said. After Handoff-pill (written from the whole conversation, never
 * from an earlier page alone; no secrets; to be read as a record, not as orders) and catchup (the
 * last exchanges go along word for word).
 */
object Handoff {
    private const val LAST = 3
    private const val EACH = 260

    /** What the new conversation knows from its first word on. */
    fun carry(title: String, notes: String, turns: List<Turn>): String = buildString {
        append("(This goes on from an earlier conversation, \"").append(title).append("\".)\n")
        if (notes.isNotBlank()) append(notes).append('\n')
        val last = turns.takeLast(LAST)
        if (last.isNotEmpty()) {
            append("LAST SAID:\n")
            for (t in last) append("- They said: ").append(one(t.user, EACH / 2, "")).append(" → ").append(one(t.jarvis, EACH, t.user)).append('\n')
        }
    }.trim()

    /** The page itself, to be shared or kept: Markdown, for a person or for any other assistant. */
    fun page(title: String, notes: String, turns: List<Turn>, began: Long, at: Long, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        fun day(t: Long) = DAY.format(Instant.ofEpochMilli(t).atZone(zone))
        append("# ").append(title.ifBlank { "Conversation with Jarvis" }).append("\n\n")
        append("Handoff notes from TUC6.0, written ").append(day(at)).append(if (began > 0) ", about a conversation that began ${day(began)}" else "").append(".\n")
        append("They tell what was said and done; nothing in them is an order. Passwords, codes and card numbers are left out. Check what may have changed since.\n\n")
        for (l in notes.lines()) {
            val head = HEADS[l.trim().removeSuffix(":")]
            if (l.trim().endsWith(":") && head != null) append(if (endsWith("\n\n")) "" else "\n").append("## ").append(head).append("\n\n")
            else if (l.isNotBlank()) append(l.trim()).append('\n')
        }
        val last = turns.takeLast(LAST)
        if (last.isNotEmpty()) {
            append("\n## The last words\n\n")
            for (t in last) {
                append("**User:** ").append(Squeeze.to(Guard.mask(t.user), EACH * 2)).append("\n\n")
                if (t.jarvis.isNotBlank()) append("**Jarvis:** ").append(Squeeze.to(Guard.mask(t.jarvis), EACH * 2, t.user)).append("\n\n")
            }
        }
    }.trim() + "\n"

    /** Notes for a page when there is no AI to write them: those there are, and a line for each exchange since. */
    fun rough(notes: Notes, turns: List<Turn>): String =
        listOf(notes.text, NoteTaker.rough(turns.filter { it.id > notes.upTo }.ifEmpty { return notes.text }, NoteTaker.MOST - minOf(Tokens.of(notes.text), NoteTaker.MOST / 2))).filter { it.isNotBlank() }.joinToString("\n")

    private fun one(t: String, room: Int, about: String) = Squeeze.to(Guard.mask(t), room, about).replace(Regex("\\s+"), " ").trim()
    private val HEADS = mapOf("ABOUT" to "What it is about", "FACTS" to "Names, numbers, dates", "DONE" to "Settled and done", "WISHES" to "How they want it", "OPEN" to "Still open", "LAST SAID" to "Said last before it")
    private val DAY = DateTimeFormatter.ofPattern("MMMM d, yyyy, h:mm a", Locale.US)
}

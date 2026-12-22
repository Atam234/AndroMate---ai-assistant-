package com.tuc6.core.hear

import com.tuc6.core.agent.Wake

/**
 * Is the person done? A fixed wait after the last sound is either slow or cuts people off. With the
 * words so far known, it can be neither: "i-on ang flashlight" is complete and is done at once,
 * "buksan ang…" is plainly not over, however long the breath.
 */
object Finish {
    const val DONE_MS = 600
    const val LIKELY_MS = 900
    const val MORE_MS = 1900

    /** Nothing ends with these. */
    private val HANGING = setOf(
        "ang", "ng", "nang", "mga", "sa", "si", "sina", "kay", "kina", "yung", "ung", "at", "tapos", "saka", "pero", "o", "kung", "para", "na", "dahil", "kasi",
        "the", "a", "an", "to", "and", "then", "or", "but", "of", "for", "with", "my", "is", "are", "that", "saying", "about",
        "uh", "um", "ah", "eh", "ano", "kuwan",
    )
    /** Orders that name nothing yet. */
    private val NEEDS_MORE = setOf(
        "buksan", "pakibuksan", "open", "i-open", "ituro", "pakituro", "ipakita", "show", "tawagan", "call", "i-call", "text", "i-text", "itext", "hanapin", "find", "search",
        "i-search", "isara", "close", "patayin", "nasaan", "asan", "saan", "where", "where's", "i-on", "i-off", "turn", "patugtugin", "paano", "how", "what", "message", "i-message",
    )
    private val FILLER = setOf("mo", "nga", "po", "please", "naman", "me", "ako", "akin", "muna", "ko")

    /** How long a quiet after [words] ends the order. */
    fun quietMs(words: String, names: Hearing.Names, wakeName: String = "jarvis"): Int {
        val said = (Wake.command(words, wakeName) ?: words).trim()
        val list = said.lowercase().split(Regex("[\\s,.!?…]+")).filter { it.isNotBlank() }
        if (list.isEmpty() || said.endsWith("…") || said.endsWith(",") || said.endsWith("-")) return MORE_MS
        // "Ano?" and "ano ito" are questions; a sentence that trails off in "ano…" is not over.
        if (list.last() in HANGING && !(list.size == 1 && list.last() == "ano")) return MORE_MS
        if (list.filter { it !in FILLER }.let { it.size <= 1 && it.all { w -> w in NEEDS_MORE } }) return MORE_MS
        return if (Hearing.whole(said, names)) DONE_MS else LIKELY_MS
    }
}

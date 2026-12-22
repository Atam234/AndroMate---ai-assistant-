package com.tuc6.core.read

import com.tuc6.core.agent.Halt
import com.tuc6.core.agent.QuickCommand

/** "Basahin mo ito", "read the whole page", "ano ang nakasulat dito": reading aloud, not pointing and not an order for the agent. */
object ReadIntent {
    enum class What { SCREEN, ANSWER }
    /** [whole]: to the end of the page, scrolling down as it goes; else what is in view. */
    data class Order(val what: What, val whole: Boolean)
    enum class Command { NEXT, BACK, AGAIN, PAUSE, GO_ON, STOP, SLOWER, FASTER }

    private val VERB = Regex("^(basahin|basahan|basa|magbasa|mag-basa|pakibasa|i-read|read out loud|read aloud|read out|read)\\b")
    private val WRITTEN = Regex("^(ano|anong|what|what's|whats)\\b.*\\b(nakasulat|nakalagay na sulat|it say|this say|that say|written|sinasabi (?:dito|diyan|nito))\\b")
    private val ANSWER = Regex("\\b(sagot|answer|reply|sinabi mo|you said|your message)\\b")
    private val WHOLE = Regex("\\b(lahat|buo|buong|dulo|all|whole|entire|everything|full|to the end|until the end|tuloy-tuloy)\\b")
    /** Words that only say "what is in front of me": with nothing else left, it is the whole view. */
    private val VIEW = setOf(
        "ito", "itong", "iyan", "yan", "iyon", "yun", "yung", "ung", "ang", "ng", "nga", "mo", "ko", "ako", "akin", "aking", "sa", "para", "nasa", "dito", "diyan", "doon", "na",
        "screen", "page", "pahina", "article", "artikulo", "text", "teksto", "sulat", "nakasulat", "letra", "mga", "salita", "words", "letters", "post", "libro", "book",
        "mensahe", "message", "messages", "email", "chat", "kwento", "story", "balita", "news", "camera", "papel", "paper", "label", "karatula", "sign",
        "this", "that", "it", "the", "me", "to", "for", "on", "my", "in", "what", "is", "of", "here", "out", "loud", "aloud", "malakas", "nang", "hanggang", "end", "until",
        "lahat", "buo", "buong", "dulo", "all", "whole", "entire", "everything", "full", "tuloy-tuloy", "mahaba", "mahabang", "long",
    )

    /** What to read, or null when [said] asks for something else ("basahin ang presyo" is a question about the screen). */
    fun parse(said: String): Order? {
        val t = QuickCommand.clean(said)
        val whole = WHOLE.containsMatchIn(t)
        if (WRITTEN.containsMatchIn(t)) return Order(What.SCREEN, whole)
        val verb = VERB.find(t) ?: return null
        val rest = t.substring(verb.range.last + 1).trim()
        if (ANSWER.containsMatchIn(rest)) return Order(What.ANSWER, whole = true)
        // "Read me a story" wants one made up; "basahin ang kwento" wants the one on the screen.
        if (Regex("^(me|ako|mo ako|mo ko|basahan)\\b.*\\b(a|an|ng) (story|kwento|kuwento|poem|tula|joke)\\b").containsMatchIn(rest) || verb.value == "basahan") return null
        val left = rest.split(Regex("[\\s,]+")).filter { it.isNotBlank() && it !in VIEW }
        return if (left.isEmpty()) Order(What.SCREEN, whole) else null
    }

    /** While it reads: what to do with it. */
    fun command(said: String): Command? = when (QuickCommand.clean(said)) {
        "next", "susunod", "sunod", "skip", "laktawan", "laktaw" -> Command.NEXT
        "back", "balik", "bumalik", "previous", "go back", "nakaraan" -> Command.BACK
        "again", "ulit", "ulitin", "repeat", "isa pa", "paki ulit", "say that again" -> Command.AGAIN
        "pause", "sandali", "saglit", "teka", "wait", "hintay", "i-pause" -> Command.PAUSE
        "continue", "go on", "resume", "ituloy", "tuloy", "tuloy mo", "magpatuloy", "sige", "sige tuloy", "sige ituloy", "keep reading", "read on", "read more", "more", "basahin pa", "ituloy ang pagbasa", "continue reading" -> Command.GO_ON
        "stop", "tigil", "itigil", "hinto", "ihinto", "tama na", "cancel", "stop reading", "itigil ang pagbasa", "enough" -> Command.STOP
        "slower", "bagalan", "mabagal", "read slower", "mas mabagal", "dahan-dahan" -> Command.SLOWER
        "faster", "bilisan", "mabilis", "read faster", "mas mabilis" -> Command.FASTER
        // "Stop mo na po", "tama na yan": a stop is a stop, however it is said.
        else -> if (Halt.meant(said)) Command.STOP else null
    }
}

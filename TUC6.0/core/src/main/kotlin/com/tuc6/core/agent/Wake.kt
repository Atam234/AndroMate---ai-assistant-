package com.tuc6.core.agent

/**
 * "Jarvis, buksan ang YouTube": finds the wake word in what the speech recognizer heard and
 * returns what came after it. Recognizers spell the name many ways (jarbis, dyarvis...), so the
 * match is on sound-alike spellings of the configured name, not on one exact word.
 */
object Wake {
    private val JARVIS_LIKE = listOf("jarvis", "jarbis", "dyarvis", "dyarbis", "djarvis", "jarvies", "jervis", "jarvish", "garvis", "jarbes")

    /** Spellings to look for: the name itself, plus sound-alikes when it is "jarvis". */
    fun spellings(name: String): List<String> {
        val n = name.lowercase().trim()
        return if (n == "jarvis") JARVIS_LIKE else listOf(n)
    }

    /**
     * Null when the wake word is not in [heard]. Otherwise the command after it, trimmed of
     * commas and politeness ("Jarvis, pakibuksan..." keeps "pakibuksan..."); "" for the name alone.
     */
    fun command(heard: String, name: String = "jarvis"): String? {
        val words = heard.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s'-]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        val names = spellings(name)
        val at = words.indexOfFirst { w -> names.any { it == w || it == w.removePrefix("hey").removePrefix("ok") } }
        if (at < 0) return null
        val original = heard.trim().split(Regex("\\s+"))
        // Same word count when the cleanup kept every word; else fall back to the cleaned words.
        val rest = if (original.size == words.size) original.drop(at + 1) else words.drop(at + 1)
        return rest.joinToString(" ").trim().trimStart(',', '.', '!', ' ').trim()
    }
}

/**
 * Should TUC point (show where) or act (do it for the user)? Pointing never touches anything, so
 * whenever the user asks to be shown ("ituro", "ipakita", "saan", "where"), it is pointing, even
 * with "paki-" or the wake name in front. An order verb before it ("buksan ang Settings at ituro
 * ang Wi-Fi") makes it an order; the agent then ends by pointing instead of tapping.
 */
object Router {
    enum class Mode { POINT, DO }

    /** Words that ask to be shown. Matched as whole words in the first few words. */
    private val SHOW = setOf(
        "ituro", "turo", "ituturo", "pakituro", "turuan", "ipakita", "pakita", "ipapakita", "pakipakita",
        "saan", "nasaan", "asan", "nasan", "san", "where", "wheres", "show", "point", "locate", "nakikita",
        "ano", "anong", "what", "which", "alin", "paano", "pano", "how", "bakit", "why", "explain", "ipaliwanag",
    )

    /** Order verbs (with the Tagalog i-/mag-/paki- forms folded away). */
    private val DO = setOf(
        "gawin", "do", "open", "buksan", "bukas", "on", "off", "patayin", "isara", "close", "turn", "tawagan", "call", "text",
        "message", "send", "ipadala", "padalhan", "play", "patugtugin", "tugtugin", "search", "type", "isulat", "set",
        "lakasan", "hinaan", "taasan", "ibaba", "lock", "mute", "unmute", "pumunta", "go", "punta", "tap", "pindutin",
        "pindot", "scroll", "enable", "disable", "kunan", "take", "picture", "share", "download", "install", "bumalik",
        "back", "home", "like", "sagutin", "reply", "save", "delete", "burahin", "remind", "alarm", "gisingin", "launch",
    )

    private val QUESTION_START = Regex("^(meron ba|may .* ba|is|are|can|does|do you)\\b", RegexOption.IGNORE_CASE)

    /** The word without paki-/i-/mag- in front ("pakibuksan" → "buksan", "i-on" → "on"). */
    private fun stem(w: String): String {
        var s = w.lowercase().trim('-', '\'', ',', '.', '?', '!')
        for (p in listOf("paki-", "paki", "mag-", "i-")) if (s.startsWith(p) && s.length > p.length + 1) { s = s.removePrefix(p); break }
        return s
    }

    fun route(text: String): Mode {
        val t = text.trim().lowercase()
        val words = t.split(Regex("[\\s,]+")).filter { it.isNotBlank() }.take(6)
        for (w in words) {
            if (w in SHOW || stem(w) in SHOW) return Mode.POINT
            if (stem(w) in DO || w in DO) return Mode.DO
        }
        if (QUESTION_START.containsMatchIn(t) || t.endsWith("?")) return Mode.POINT
        return Mode.DO
    }
}

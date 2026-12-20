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

/** Should TUC point (show where) or act (do it for the user)? */
object Router {
    enum class Mode { POINT, DO }

    private val POINT_START = Regex(
        "^(saan|nasaan|asan|nasan|where|what|ano|anong|alin|which|paano|pano|how|bakit|why|meron ba|may .* ba|ituro|turo|show me|explain|ipaliwanag|is|are|can|does|do you)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val DO_START = Regex(
        "^(paki|pa-?|gawin|do|open|buksan|bukas|i-?on|i-?off|patayin|isara|close|turn|tawagan|call|i-?call|text|i-?text|message|i-?message|send|i-?send|ipadala|padalhan|play|i-?play|patugtugin|tugtugin|i-?search|mag-?search|search|hanapin mo|i-?type|type|isulat|i-?set|set|lakasan|hinaan|taasan|ibaba|i-?lock|lock|i-?mute|mute|i-?unmute|pumunta|go to|punta|i-?tap|tap|pindutin|pindot|i-?scroll|scroll|mag-?scroll|i-?enable|enable|i-?disable|disable|kunan|take|mag-?picture|i-?share|share|i-?download|download|i-?install|bumalik|go back|back|home|i-?like|like|sagutin|reply|i-?reply|i-?save|save|i-?delete|delete|burahin|i-?remind|remind|gisingin|wake me|alarm)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun route(text: String): Mode {
        val t = text.trim().lowercase()
        if (DO_START.containsMatchIn(t)) return Mode.DO
        if (POINT_START.containsMatchIn(t) || t.endsWith("?")) return Mode.POINT
        return Mode.DO
    }
}

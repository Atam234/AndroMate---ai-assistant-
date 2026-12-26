package com.tuc6.core.agent

/**
 * "Stop", however it is said: "stop mo na po", "tigil!", "tama na yan", "huwag ka nang mag-scroll".
 * It ends whatever TUC is doing. "Stop the music" is about the music and is not this.
 * [then]: an order that came in the same breath ("stop, i-scroll pataas"), "" for none.
 */
data class Halt(val then: String = "") {
    companion object {
        private const val STEM = "(?:i-?|is-?|e-?|mag-?|nag-?)?(?:stop|stap|istop|istap|estop|stopp?ed|stopping)(?: it)?"
        private const val WORDS = "$STEM|i-?tigil(?: mo)?|tigil|tumigil|tigilan(?: mo)?|pigilan|hinto|i-?hinto|huminto|hintuan|halt|i-?cancel|cancel|kansel|ikansel|kanselahin|abort|awat|enough|" +
            "tama na|tamana|sapat na|(?:hu)?wag na|ayoko na|ayaw ko na|never ?mind|hold it"
        private val STOP = Regex("(?:^|\\s)($WORDS)(?=\\s|$)")
        /** "Huwag mong ituloy", "don't scroll": a no to what is being done. */
        private val NO_MORE = Regex("(?:^|\\s)(?:huwag|wag|huag|don't|dont|do not)(?: mo| mong| ka| kang| na| nang| ng| you)* (?:ituloy|itutuloy|gawin|gagawin|do|continue|mag-?tuloy|magpatuloy|pag-?)?(?:\\s|$)")
        private val NO_SCROLL = Regex("(?:^|\\s)(?:huwag|wag|huag|don't|dont|do not)(?: mo| mong| ka| kang| na| nang| ng)* (\\S+)")
        private val WAY = Regex("(?<=\\s|^)(?:pa-?taas|pa-?itaas|up|pa-?baba|pa-?ibaba|down|pa-?kaliwa|left|pa-?kanan|right)(?=\\s|$)")
        private val SCROLLING = Regex("(?:^|\\s)(?:scrolling|pag-?i?-?scroll|(?:ang|yung|the) (?:scroll|pag\\S*))(?=\\s|$)")
        /** Said alone while something goes on by itself: "teka", "wait". */
        private val HOLD = Regex("^(?:teka|sandali|saglit|wait|hintay|pause|i-?pause|hold on|hep|hoy|oy)(?: na| lang| muna| ka| po| nga)*$")

        /** "Walang tigil", "until I say stop": how long to go on, not a stop. */
        private val GO_ON = Regex("\\b(wala(?:ng)? (?:tigil|hinto|tigilan|hintuan)|non-?stop|non stop|without stopping|don't stop|dont stop|do not stop|(?:hu)?wag (?:ka |mo |kang |mong )?(?:nang? )?(?:tumigil|huminto|titigil|hihinto|i-?stop|mag-?stop|itigil|ihinto)|hanggang\\b.*|until\\b.*)")
        /** What may stand next to a stop without changing it. */
        private val AROUND = setOf(
            "na", "ka", "mo", "ko", "po", "ang", "yung", "ung", "the", "it", "that", "this", "yan", "iyan", "ito", "iyon", "yun", "muna", "now", "ngayon", "agad", "please", "pls", "nga", "naman",
            "sabi", "sinabi", "said", "i", "ay", "eh", "e", "ah", "oh", "hoy", "uy", "hey", "ok", "okay", "o", "sige", "lang", "kana", "nang", "ng", "sa", "dyan", "diyan", "jan", "dito", "there", "here",
            "jarvis", "jarbis", "tuc", "ginagawa", "ginagawa mo", "doing", "what", "you're", "youre", "are", "you", "lahat", "everything", "all", "pagbasa", "pagbabasa", "reading", "basa", "magbasa", "scrolling",
            "talking", "speaking", "salita", "magsalita", "pagsasalita", "working", "agent", "order", "utos", "task", "ako", "kong", "hindi", "no", "wait", "teka", "sandali", "again", "ulit", "uli", "just", "right", "page", "screen",
            "utos", "command", "action", "guiding", "pointing", "pagturo", "tour", "lesson", "guide", "gabay", "paggabay", "mag", "pag", "i",
        )
        private val JOIN = setOf("tapos", "at", "saka", "and", "then", "pagkatapos", "instead", "sa", "halip", "kundi")

        /** The stop in [said], or null when it asks for something else. */
        fun parse(said: String): Halt? {
            val t = " " + clean(said) + " "
            if (GO_ON.containsMatchIn(t)) return null
            // "Itigil ang live" ends the Live talk, and does not start one either.
            if (Own.parse(QuickCommand.clean(said)) != null) return null
            // "Huwag kang mag-scroll pababa" is a stop; "huwag pababa, pataas" is a way ([Motion]).
            NO_SCROLL.find(t)?.let { m -> if (Motion.scrolls(m.groupValues[1]) && rest(t.removeRange(m.range).replace(WAY, " "), "") == "") return Halt() }
            NO_MORE.find(t)?.let { m -> if (rest(t.removeRange(m.range), "") == "") return Halt() }
            val first = STOP.find(t) ?: return null
            // All the stops go ("stop, stop, tama na"), then see what is left.
            val left = STOP.replace(t, " ").replace(Regex("\\s+"), " ").trim()
            // "Stop scrolling down", "itigil ang pag-scroll pababa": the scrolling is what ends.
            if (SCROLLING.containsMatchIn(left) && rest(left.replace(WAY, " "), "") == "") return Halt()
            val then = rest(left, said) ?: return null
            if (then.isEmpty()) return Halt()
            // "Stop the music", "itigil ang alarm": about another thing.
            val lead = left.split(' ').first()
            if (lead in setOf("ang", "the", "yung", "ung", "my")) return null
            // The order must come after the stop: "buksan ang YouTube tapos stop" is not this.
            if (left.isNotEmpty() && t.indexOf(then.lowercase().substringBefore(' ')) < first.range.first) return null
            return if (QuickCommand.parse(then) != null || Router.wants(then) != null) Halt(then) else null
        }

        /**
         * While something is going on, a stop anywhere in a short sentence is meant for it, also when
         * the words around it were misheard. The music and the alarm still are other things.
         */
        fun meant(said: String): Boolean {
            if (parse(said) != null) return true
            if (Own.parse(QuickCommand.clean(said)) != null) return false
            val t = " " + clean(said) + " "
            if (HOLD.matches(t.trim())) return true
            return STOP.containsMatchIn(t) && !GO_ON.containsMatchIn(t) && !OTHER.containsMatchIn(t) && t.trim().split(' ').size <= 9
        }
        private val OTHER = Regex("\\b(music|musika|kanta|tugtog|song|video|alarm|timer|call|tawag|recording|download|sms|message|mensahe|bus|stopwatch)\\b")

        private fun clean(s: String) = s.lowercase().replace('’', '\'').replace(Regex("[^\\p{L}\\p{N}\\s'-]"), " ").replace(Regex("\\s+"), " ").trim().let(Motion::joined)

        /** What is left once the words that change nothing are gone: "" for nothing, null when it is unclear. */
        private fun rest(left: String, said: String): String? {
            val words = left.trim().split(' ').filter { it.isNotBlank() }
            if (words.all { it in AROUND || Motion.scrolls(it) }) return ""
            if (said.isEmpty()) return null
            val at = words.indexOfFirst { it !in AROUND && it !in JOIN }
            return words.drop(at.coerceAtLeast(0)).joinToString(" ").ifBlank { null }
        }
    }
}

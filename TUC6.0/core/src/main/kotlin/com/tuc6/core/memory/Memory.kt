package com.tuc6.core.memory

import com.tuc6.core.llm.JsonTools
import com.tuc6.core.safety.Guard
import com.tuc6.core.snap.TextMatch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** One thing the user told about themselves, in their own words, and when. */
@Serializable
data class Fact(val text: String, val at: Long = 0)

/**
 * What Jarvis remembers about the person: "si Ana ang kapatid ko", "nakatira ako sa Cebu", "lagi mong
 * paikliin ang sagot". Only what they said themselves; never a password, a code or a card number.
 * Newest last. Nothing in here changes: every change gives a new memory.
 */
data class Memory(val facts: List<Fact> = emptyList()) {
    sealed class Kept {
        /** [instead]: what it takes the place of. */
        data class Added(val memory: Memory, val fact: Fact, val instead: Fact? = null) : Kept()
        /** It was known already. */
        data class Known(val fact: Fact) : Kept()
        data object Secret : Kept()
        data object Full : Kept()
        data object Nothing : Kept()
    }

    fun keep(said: String, now: Long): Kept {
        val t = tidy(said)
        if (t.length < 3 || words(t).isEmpty()) return Kept.Nothing
        if (secret(t)) return Kept.Secret
        facts.firstOrNull { TextMatch.normalize(it.text) == TextMatch.normalize(t) }?.let { return Kept.Known(it) }
        val fact = Fact(t, now)
        // "Ang paborito kong kulay ay pula", after it was blue: there is one favourite, the later one.
        val about = subject(t)
        val old = about?.let { a -> facts.firstOrNull { subject(it.text) == a } }
        if (old != null) return Kept.Added(Memory(facts - old + fact), fact, old)
        if (facts.size >= MOST) return Kept.Full
        return Kept.Added(Memory(facts + fact), fact)
    }

    /** Those that speak about all of [what]: "si Ana", "ang kulay". */
    fun about(what: String): List<Fact> {
        val w = words(what)
        if (w.isEmpty()) return emptyList()
        fun has(f: Fact) = words(f.text).let { there -> w.all { a -> there.any { same(a, it) } } }
        return facts.filter(::has)
    }

    fun without(gone: List<Fact>) = Memory(facts - gone.toSet())

    /**
     * Whom "kapatid ko" or "my wife" means, when they told so: the name to look for in the contacts.
     * Null when it is not known, or could be several people.
     */
    fun who(said: String): String? {
        val t = said.lowercase().trim().trimEnd('.', '?', '!')
        val role = (Regex("^(?:(?:si|kay|ang|yung|iyong|sa|the) )*(.+?) ko$").find(t) ?: Regex("^my (.+)$").find(t))?.groupValues?.get(1)?.let(TextMatch::normalize)?.takeIf { it.isNotBlank() } ?: return null
        val found = facts.mapNotNull { f ->
            NAMED.firstNotNullOfOrNull { (r, name, what) -> r.find(f.text.trimEnd('.'))?.let { m -> m.groupValues[name].trim() to TextMatch.normalize(m.groupValues[what]) } }?.takeIf { it.second == role }?.first
        }.distinctBy { it.lowercase() }
        return found.singleOrNull()
    }

    /** For the AI: what is known, newest first as far as there is room, and how to treat it. "" when there is nothing. */
    fun told(): String {
        if (facts.isEmpty()) return ""
        var left = LETTERS
        val some = facts.reversed().takeWhile { left -= it.text.length + 3; left > 0 }
        return "What this person has told you about themselves, newest first, in their own words (\"ko\", \"ako\", \"my\" and \"I\" are them; when two disagree the newer one counts):\n" +
            some.joinToString("\n") { "- ${it.text}" } +
            "\nUse it when it helps, without repeating it back or saying that you remember. \"Tawagan ang kapatid ko\" means the person named there. How they want you to answer holds for every answer. It is private: nothing of it goes into a message or a post unless they ask for that, and into a web search only a place or a thing the search needs, never the name, number or address of a person."
    }

    fun encode(): String = JsonTools.json.encodeToString(ListSerializer(Fact.serializer()), facts)

    companion object {
        const val MOST = 200
        private const val LONGEST = 240
        private const val LETTERS = 5_000

        fun decode(s: String): Memory = Memory(runCatching { JsonTools.json.decodeFromString(ListSerializer(Fact.serializer()), s) }.getOrDefault(emptyList()))

        private fun tidy(s: String) = s.replace(Regex("[\\s\\n\\r]+"), " ").trim(' ', '.', ',', ':', '"', '\u201c', '\u201d', '-').take(LONGEST).trim()
            .let { if (it.length > 1 && it[1].isUpperCase()) it else it.replaceFirstChar { c -> c.uppercase() } } // "Si Ana", but "iPhone"

        /** A fact as Jarvis says it to the person it is about: "kapatid ko" is "kapatid mo" to them. */
        fun back(fact: String): String {
            val s = fact.replace(Regex("\\bI am\\b"), "you are").replace(Regex("\\bI['\u2019]m\\b"), "you're").replace(Regex("\\bI was\\b"), "you were")
            return Regex("(?<![\\p{L}\\p{N}'-])(?:${SIDES.keys.joinToString("|")}|I)(?![\\p{L}\\p{N}'-])", RegexOption.IGNORE_CASE).replace(s) { m ->
                val w = m.value
                val n = if (w == "I") "you" else if (w == "i") w else if (m.range.first == 0 && w.equals("ako", ignoreCase = true)) "ikaw" else SIDES.getValue(w.lowercase())
                if (w[0].isUpperCase() && w != "I") n.replaceFirstChar { it.uppercase() } else n
            }
        }
        private val SIDES = mapOf("ko" to "mo", "kong" to "mong", "ako" to "ka", "akong" to "kang", "akin" to "iyo", "aking" to "iyong", "namin" to "ninyo", "kami" to "kayo", "mo" to "ko", "mong" to "kong", "ka" to "ako", "kang" to "akong", "my" to "your", "me" to "you", "mine" to "yours", "myself" to "yourself", "your" to "my")

        /** Passwords, codes and card numbers have no place in here, whoever asks for it. */
        fun secret(t: String): Boolean = Guard.sensitive(t) || SECRET.containsMatchIn(t) || Regex("(?:\\d[ -]?){12,19}").containsMatchIn(t)
        private val SECRET = Regex("(?i)\\b(?:pass ?words?|passcodes?|passwd|pw|pin ?(?:code|number|ko|ng|is|ay)|mpin|otp|cvv|cvc|seed phrase|recovery (?:phrase|code)|private key|api key|verification code|security (?:code|question)|atm|kontrasenyas)\\b")

        /**
         * The AI thinks that this is worth keeping: only when it is about what the person just [said]
         * themselves (or they asked for something to be remembered), never what stands on a screen or
         * on a website. "" when it is not.
         */
        fun fit(fact: String, said: String): String {
            val t = tidy(fact)
            val mine = words(said)
            return t.takeIf { it.length >= 3 && (MemoryIntent.asks(said) || words(it).any { a -> a.length > 2 && mine.any { b -> same(a, b) } }) }.orEmpty()
        }

        private val TAG = Regex("\\s*\\[\\[\\s*remember\\s*:?\\s*([^\\]]*)]]?", RegexOption.IGNORE_CASE)
        private val OPEN = Regex("\\s*\\[\\[?\\s*(?:r|re|rem|reme|remem|rememb|remembe|remember\\b[^\\]]*)?$", RegexOption.IGNORE_CASE)
        /** What a reply asks to have kept: "[[remember: Si Ana ang kapatid ko]]" at its end; "" for nothing. */
        fun tagged(reply: String) = TAG.find(reply)?.groupValues?.get(1)?.trim().orEmpty()
        /** The reply without that, also while it is still being written. */
        fun bare(reply: String) = reply.replace(TAG, "").replace(OPEN, "")

        private val SMALL = setOf(
            "ang", "ng", "mga", "sa", "si", "ni", "na", "ko", "ako", "ay", "at", "mo", "ka", "po", "ito", "yan", "iyan", "yung", "iyong", "kay", "nga", "ba", "kong", "akin", "aking", "ung", "nang",
            "the", "a", "an", "is", "are", "am", "i", "my", "me", "that", "this", "of", "in", "on", "to", "and", "was", "about", "tungkol", "im", "it",
        )
        private fun words(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filterTo(LinkedHashSet()) { it.isNotEmpty() && it !in SMALL }
        /** "Kapatid" and "kapatid ko", "kulay" and "kulayan": the same word in another form. */
        private fun same(a: String, b: String) = a == b || a.length > 4 && b.length > 4 && (a.startsWith(b) || b.startsWith(a))

        /**
         * What a fact is about, when it can only have one answer: "paborito kulay" of "ang paborito kong
         * kulay ay asul". Not for people: one can have two sisters.
         */
        private fun subject(t: String): String? {
            val m = Regex("^(?:ang |yung |my |our )?(.{3,60}?)(?: ay | is | are |: ?| = )(.+)$", RegexOption.IGNORE_CASE).find(t)
                ?: Regex("^(nakatira|pinanganak|ipinanganak|nagtatrabaho|nag-aaral) (?:na )?ako\\b(.+)$", RegexOption.IGNORE_CASE).find(t)
                ?: Regex("^i (live|work|was born|study)\\b(.+)$", RegexOption.IGNORE_CASE).find(t) ?: return null
            val w = words(m.groupValues[1])
            if (w.isEmpty() || w.any { it in MANY_OF }) return null
            return w.sorted().joinToString(" ")
        }
        private val MANY_OF = setOf("kapatid", "anak", "kaibigan", "pinsan", "tito", "tita", "kuya", "ate", "sister", "brother", "sisters", "brothers", "son", "daughter", "child", "kids", "friend", "friends", "cousin", "uncle", "aunt", "pamangkin", "apo", "kaklase", "katrabaho", "classmate", "officemate", "allergy", "allergic", "gusto", "ayaw")

        /** The ways to say who somebody is; which group is the name, which one what they are. */
        private const val NAME = "((?:[A-Z\u00d1][\\p{L}.'-]*)(?: [A-Z\u00d1][\\p{L}.'-]*){0,3})"
        private val NAMED: List<Triple<Regex, Int, Int>> = listOf(
            // "Si" stands before a name, so it may be written small.
            Triple(Regex("^[Ss]i ([\\p{L}.'-]+(?: [\\p{L}.'-]+){0,3}?) (?:ay )?(?:ang|yung|iyong) (.+?) ko$"), 1, 2),
            Triple(Regex("^(?:[Aa]ng |[Yy]ung )?(?:pangalan ng )?(.+?) ko (?:ay )?si ([\\p{L}.'-]+(?: [\\p{L}.'-]+){0,3})$"), 2, 1),
            Triple(Regex("^(?:[Aa]ng )?pangalan ng (.+?) ko ay $NAME$"), 2, 1),
            Triple(Regex("^[Mm]y (.+?)(?:'s name)? is (?:called |named )?$NAME$"), 2, 1),
            Triple(Regex("^$NAME is my (.+)$"), 1, 2),
        )
    }
}

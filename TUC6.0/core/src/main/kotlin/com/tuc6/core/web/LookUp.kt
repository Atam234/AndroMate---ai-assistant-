package com.tuc6.core.web

import com.tuc6.core.snap.TextMatch

/**
 * Something to be found out on the internet. An empty [query] with [news]: today's headlines.
 * [how]: what they want to get done, when it is about how to do it; [site]: on which website, if known.
 * [pictures]: they want to see it. [pages]: where Gemini believes the owner explains it; looked at, not trusted.
 * [real]: that is done by hand, not on a screen. [explain]: they want a thing explained, part by part, with pictures.
 * [quick]: one small fact is wanted, soon, and not a study of it. [more]: the same question in other words, to
 * find websites the first ones do not. [sites] and [shots]: how many websites and pictures they asked for, 0 when
 * they did not say.
 */
data class LookUp(
    val query: String, val news: Boolean = false, val how: String = "", val site: String = "", val pictures: Boolean = false, val pages: List<String> = emptyList(),
    val quick: Boolean = false, val more: List<String> = emptyList(), val sites: Int = 0, val shots: Int = 0,
    val real: Boolean = false, val explain: Boolean = false,
) {
    /** How many websites an answer names at most, and how many pictures it shows. */
    val mostSites: Int get() = if (sites > 0) minOf(sites, SITES) else if (quick) 8 else if (explain) 10 else SITES
    val mostShots: Int get() = if (shots > 0) minOf(shots, SHOTS) else if (quick) 3 else SHOTS

    /** The words that matter in it. */
    val words: Set<String> get() = "$query $how".lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filterTo(mutableSetOf()) { it.length > 2 && it !in SMALL }

    /** Those that tell what it is about: "github", not "create" or "account". Names (written large) first. */
    val telling: List<String> by lazy {
        val all = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }
        fun name(w: String) = w[0].isUpperCase() && w.lowercase() !in SMALL
        // Every sentence starts large: the first word is a name for certain only when the name goes on ("Mayon Volcano").
        val first = all.firstOrNull()?.takeIf { name(it) && it.lowercase() !in COMMON }
        val later = all.drop(1).filter(::name)
        val names = if (first != null && all.getOrNull(1)?.let(::name) == true) listOf(first) + later else later + listOfNotNull(first)
        val rest = all.map { it.lowercase() }.filter { it.length > 2 && it !in SMALL && it !in COMMON }
        (names.map { it.lowercase() } + rest).distinct().ifEmpty { all.map { it.lowercase() }.filter { it !in SMALL }.distinct() }
    }

    /** How much of what it is about is in [text], 0 to 1. A word counts in its other forms too ("mountains"). */
    fun about(text: String): Float {
        if (telling.isEmpty()) return 1f
        val there = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filterTo(HashSet()) { it.length > 1 }
        return telling.count { w -> w in there || w.length > 4 && there.any { it.startsWith(w.dropLast(if (w.length > 6) 2 else 1)) } } / telling.size.toFloat()
    }

    /** [query] with what tells most in front: some engines look hardest at the first word ("create" is a game, not GitHub). */
    val namesFirst: String get() {
        val all = query.split(Regex("\\s+")).filter { it.lowercase() !in SMALL }
        return all.sortedBy { w -> telling.indexOf(w.lowercase().trim { !it.isLetterOrDigit() }).let { if (it < 0) 99 else it } }.joinToString(" ").ifBlank { query }
    }

    companion object {
        const val SITES = 20
        const val SHOTS = 15
        private val COUNTS = mapOf(
            "isa" to 1, "isang" to 1, "one" to 1, "dalawa" to 2, "dalawang" to 2, "two" to 2, "tatlo" to 3, "tatlong" to 3, "three" to 3, "apat" to 4, "four" to 4, "lima" to 5, "limang" to 5, "five" to 5,
            "anim" to 6, "six" to 6, "pito" to 7, "pitong" to 7, "seven" to 7, "walo" to 8, "walong" to 8, "eight" to 8, "siyam" to 9, "nine" to 9, "sampu" to 10, "sampung" to 10, "ten" to 10,
            "labindalawa" to 12, "labindalawang" to 12, "twelve" to 12, "labinlima" to 15, "labinlimang" to 15, "labing lima" to 15, "labing limang" to 15, "fifteen" to 15,
            "dalawampu" to 20, "dalawampung" to 20, "bente" to 20, "beinte" to 20, "twenty" to 20, "tatlumpu" to 30, "tatlumpung" to 30, "thirty" to 30,
        )
        private const val MANY = "maraming|marami|madaming|madami|many|lots of|a lot of|several|iba't ibang|different"
        private val COUNT = "((?:\\d{1,3}|${COUNTS.keys.sortedByDescending { it.length }.joinToString("|")}|$MANY)(?: na| ng| mga| pong| different| iba't ibang| ibang| more| pang?)*)"
        private val SAID_SITES = Regex("\\b$COUNT (?:web ?sites?|sites?|web ?pages?|sources?|links?|pinagkunan|pinagmulan)\\b")
        private val SAID_SHOTS = Regex("\\b$COUNT (?:pictures?|pics?|photos?|images?|larawan|litrato|imahe)\\b")
        private fun number(m: MatchResult?): Int = m?.groupValues?.get(1)?.let { c -> Regex("^\\d+").find(c)?.value?.toInt() ?: COUNTS.entries.sortedByDescending { it.key.length }.firstOrNull { c == it.key || c.startsWith(it.key + " ") }?.value } ?: 0

        /** Words of every other instruction: a page that shares only these with the question is about something else. */
        private val COMMON = setOf("create", "make", "new", "account", "accounts", "website", "site", "page", "online", "app", "apps", "screenshot", "sign", "signup", "login", "log", "register", "registration", "free", "guide", "tutorial", "best", "get", "set", "setup", "open", "start", "add", "change", "find", "help", "easy", "official", "web", "internet", "picture", "pictures", "photo", "photos", "image", "images", "gumawa", "mag", "pag", "sa", "na", "ng", "gawin")
        private val SMALL = setOf("a", "an", "to", "of", "in", "on", "at", "is", "do", "i", "my", "ng", "sa", "na", "it", "ito", "iyan", "iyon", "yan", "yun", "who", "when", "why", "where", "which", "sino", "saan", "bakit", "kailan", "alin", "the", "and", "for", "with", "how", "what", "from", "your", "you", "can", "does", "did", "are", "was", "that", "this", "into", "using", "use", "phone", "android", "mobile", "ang", "mga", "paano", "ako", "ano", "para", "kung", "step", "steps")
        private val POINTS = setOf("doon", "dun", "diyan", "dyan", "dito", "rito", "iyan", "yan", "iyon", "yun", "yon", "ito", "to", "niyan", "nyan", "nito", "niyon", "noon", "pa", "iba", "ibang", "isa", "pang", "that", "this", "it", "those", "these", "them", "there", "more", "else", "other")
        private const val SEEN = "(?:pictures?|pics?|photos?|images?|larawan|litrato|imahe)"
        private val LOOKS = listOf(
            Regex("^(?:ipakita|pakita|pakipakita|ipakita mo|pakita mo|show|show me|hanap|hanapin|hanapan|maghanap|magpakita|kumuha|ikuha|kuhanan|find|find me|get|get me|search|search for|bigyan|give me|gusto ko ng|gusto kong makita ang|i want to see|let me see)\\b(?: mo| ka| pa| nga| naman| po| ako| sa akin| sakin| me| us| ng| ang| a| the| some| mga)*\\s+$SEEN (?:ng|ni|nina|of|sa|nila|para sa)(?: mga| the| a| an| isang)* (.+)$"),
            Regex("^(?:ano|anong|ano po|ano ba)(?: ang| po| ba)*\\s+(?:itsura|hitsura|mukha)(?: po| ba)* (?:ng|ni|nina)(?: mga)? (.+)$"),
            Regex("^what (?:does|do|did) (?:the |a |an )?(.+?) look like$"),
            Regex("^$SEEN (?:ng|ni|of)(?: mga| the)? (.+)$"),
        )
        private val MINE = Regex("^(?:ko|akin|me|mine|sarili ko|myself|gallery|screen|camera)\\b|^(?:ito|iyan|yan|this|that|dito|here)\\b|\\bsa (?:gallery|phone|cellphone|cp)\\b")

        /** "… na may larawan", "with pictures and arrows": it is to be taught with pictures, whatever it is. */
        private val WITH = Regex(
            "(?:\\b(?:na|nang|at|and|yung)\\s+)?\\b(?:may|meron|merong|with|gamit|gamitan|gumamit|kasama|kasamang|using|lagyan mo|lagyan|samahan mo|samahan)\\b(?:\\s+(?:ng|ang|mga|some|many|kasamang|maraming|madaming|marami|lots of|$COUNT))*\\s*\\b$SEEN\\b" +
                "(?:\\s+(?:at|and|na may|with|kasama ang|may)\\s+(?:mga |some )?(?:paliwanag|explanations?|turo|pag-?tuturo|arrows?|steps?|hakbang))*",
        )
        /** What an explanation is asked for with, before what it is about. */
        private val TELL = Regex(
            "^(?:(?:ipaliwanag|pakipaliwanag|paliwanag|magpaliwanag|explain|describe|ilarawan|ituro|pakituro|turuan|teach|tell|sabihin|ikwento|give|bigyan|gusto kong (?:malaman|maintindihan)|i want to (?:know|learn|understand)|ano|anong|anu|what)\\b" +
                "(?:\\s+(?:mo|ka|ako|akong|kami|sa|akin|sakin|amin|ko|po|nga|naman|me|us|ba|ang|yung|kung|is|are|about|the|tungkol|to|ng))*\\s+)+",
        )
        /** [said] without "na may larawan"; the same when that is not in it. */
        fun bare(said: String): String = Regex(WITH.pattern, RegexOption.IGNORE_CASE).replace(said, " ").replace(Regex("\\s+"), " ").trim().trimEnd(',')
        /** They want it with pictures. */
        fun wantsPictures(said: String): Boolean = Regex(WITH.pattern, RegexOption.IGNORE_CASE).containsMatchIn(said)

        private val RESEARCH = Regex("\\b(?:(?:mag|i|pag)?[- ]?(?:re|ri)?sear?ch(?:in|an)?|(?:mag|i)?[- ]?(?:re|ri)serts?|(?:mag)?saliksik(?:in)?|look ?up|find out)\\b")
        /** Of the words above only these mean "find out for me"; plain "search" is an order for the app in front. */
        private val FOR_ME = Regex("\\b(?:(?:mag|i|pag)?[- ]?(?:re|ri)sear?ch(?:in|an)?|(?:mag|i)?[- ]?(?:re|ri)serts?|(?:mag)?saliksik(?:in)?|look ?up|find out)\\b")
        private val GET = Regex("\\b(?:mag|i)?(?:hanap|hanapin|hanapan|kumuha|kunin|kuha|kunan|ikuha|bigyan|ipakita|pakita|magpakita|maglagay|lagyan|gumamit|gamitin|gamit|using|basahin|magbasa|search|find|get|give|show|use|read|include|with|need|kailangan|gusto)\\b")
        private val NEWS = Regex("\\b(?:balita|balitang|balitaan|news|headline|headlines)\\b")
        private val WANTS_NEWS = Regex("\\b(?:ano|anong|anu|may|meron|mga|hanap|hanapin|hanapan|maghanap|bigyan|sabihin|sabihan|balitaan|latest|pinakabago|pinakabagong|bagong|ngayon|today|what|whats|tell|give|get|find|show|search|kumusta|kamusta)\\b")
        /** Orders for an app, a place on the screen or a message, not questions to the internet. */
        private val OTHER = Regex("\\b(?:buksan|open|isara|close|ituro|pakituro|nasaan|saan|where|basahin|read|type|itype|tap|click|pindutin|share|ishare|post|ipost|send|ipadala|text|message|scroll|download|install|youtube|facebook|tiktok|messenger|app|notification|notifications|note|notes)\\b")
        private val FILLER = Regex(
            "\\b(?:jarvis|please|paki|pakiusap|nga|naman|po|ka|mo|ako|ko|akin|para|sakin|natin|tayo|me|us|for|lang|muna|daw|kung|ano|anong|anu|may|meron|hanap|hanapin|hanapan|maghanap|bigyan|sabihin|sabihan|give|tell|get|find|show|search|" +
                "sa google|google|sa internet|internet|sa web|online|on the web|on the internet|what|whats|is|are|the|mga|about|tungkol|regarding|hinggil|ngayon|ngayong araw|today|latest|pinakabago|pinakabagong|bagong|kumusta|kamusta)\\b",
        )
        private val EDGE = Regex("^(?:(?:ang|ng|sa|na|at|in|on|of|and|ba|yung|iyong|a|an)\\b\\s*)+|(?:\\s*\\b(?:ang|ng|sa|na|at|in|on|of|and|ba|yung|for|to))+$")

        /** Plainly asked for ("mag-research ka ng…", "ano ang balita?"), or null. Anything less plain is for the AI to tell. */
        fun of(said: String): LookUp? {
            val t = said.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s'&+.-]"), " ").replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty() || t.split(' ').size > 30) return null
            val sites = SAID_SITES.find(t)
            val shots = SAID_SHOTS.find(t)
            // "20 website", "15 pictures": how many, not what about.
            fun LookUp.counted() = copy(sites = number(sites), shots = number(shots))
            val see = SAID_SHOTS.replace(t, "pictures").trimEnd('.', '-').replace(Regex("^(?:(?:hey|please|paki|jarvis) )+|(?: (?:please|po|nga|naman|sa google|online|sa internet))+$"), "")
            for (r in LOOKS) r.find(see)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && !MINE.containsMatchIn(it) }?.let { return LookUp(asWritten(it, said), pictures = true).counted() }
            val news = NEWS.containsMatchIn(t)
            // "Hanapan mo ako ng 20 website tungkol sa…": only the internet has those.
            val research = FOR_ME.containsMatchIn(t) || sites != null && GET.containsMatchIn(t)
            if (!research && !news && WITH.containsMatchIn(t) && !MINE.containsMatchIn(t.substringAfter(WITH.find(t)!!.value).trim())) {
                val topic = TELL.replace(WITH.replace(t, " ").replace(Regex("\\s+"), " ").trim(), "").trim(' ', '.', '-')
                if (topic.length > 1 && !OTHER.containsMatchIn(topic)) return LookUp(asWritten(topic, said), explain = true).counted()
            }
            if (!research && !(news && WANTS_NEWS.containsMatchIn(t))) return null
            var q = SAID_SHOTS.replace(SAID_SITES.replace(t, " "), " ")
            if (OTHER.containsMatchIn(q)) return null
            q = (if (research) RESEARCH.replace(q, " ") else q).replace(NEWS, " ")
            if (sites != null || shots != null) q = GET.replace(q, " ")
            q = FILLER.replace(q, " ").replace(Regex("(?<=\\s|^)(?:mag|i|pag)?-(?=\\s|$)"), " ").replace(Regex("\\b(?:mag|pag)\\b"), " ").replace(Regex("\\s+"), " ").trim(' ', '-', '.')
            repeat(2) { q = EDGE.replace(q, "").trim(' ', '-', '.') }
            if (q.isEmpty() && !news) return null
            // "Mag-research ka pa tungkol doon": what "doon" is stands in what was said before, and the AI knows that.
            if (!news && q.split(' ').all { it in POINTS }) return null
            return LookUp(asWritten(q, said), news).counted()
        }

        /** As they wrote it: "AI", not "ai". */
        private fun asWritten(q: String, said: String) = q.split(' ').joinToString(" ") { w -> Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(w) + "(?![\\p{L}\\p{N}])").find(said)?.value ?: w }

        internal fun same(a: String, b: String) = TextMatch.normalize(a) == TextMatch.normalize(b)
    }
}

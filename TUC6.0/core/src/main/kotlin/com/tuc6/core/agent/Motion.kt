package com.tuc6.core.agent

/**
 * "I-scroll pataas", "scroll down a little", "pababa hanggang sa Bluetooth": which way the page
 * goes and how far, understood on the phone. An AI is not asked: it takes longer than the scroll
 * itself, and it can get the direction wrong.
 *
 * [direction] is what is shown next: UP is what is higher up on the page, whichever way a finger
 * would move for it. Only "swipe" is about the finger: "swipe up" is Direction.DOWN.
 */
data class Motion(
    val direction: Direction,
    val far: Far = Far.PAGE,
    val times: Int = 1,
    val pace: Pace = Pace.NORMAL,
    /** Goes on until this is on the screen; "" for none. */
    val until: String = "",
) {
    /** KEEP goes on until told to stop. */
    enum class Far { LITTLE, PAGE, END, KEEP }
    enum class Pace { SLOW, NORMAL, FAST }

    private val way get() = direction.name.lowercase()

    /** What it is doing, for the screen and for Gemini: "scrolling up". */
    fun doing(): String = "scrolling $way" + when {
        until.isNotBlank() -> " to find $until"
        far == Far.KEEP -> " without stopping"
        far == Far.END -> " to the ${if (direction == Direction.UP) "top" else "end"}"
        else -> ""
    }

    /** The plain order for it, which [parse] understands again. */
    fun order(): String = when {
        until.isNotBlank() -> "scroll $way until $until"
        far == Far.KEEP -> "keep scrolling $way"
        far == Far.END -> "scroll $way to the end"
        far == Far.LITTLE -> "scroll $way a little"
        times > 1 -> "scroll $way $times times"
        else -> "scroll $way"
    }

    companion object {
        /**
         * The scroll that was ordered, or null when [said] is something else. [last]: the scroll going
         * on now or just done, so that "pa", "konti pa", "bilisan" and "sobra" mean something.
         */
        fun parse(said: String, last: Motion? = null): Motion? {
            var t = joined(QuickCommand.clean(said).replace(Regex("[,.;:!?…\"]+"), " ").replace(Regex("\\s+"), " ").trim())
            t = t.replace(NOT_THAT, "").replace(THIS_NOT_THAT, "$1").replace(FIRST, "").trim()
            if (t.isEmpty() || t.length > 90) return null
            if (last != null && TOO_FAR.matches(t)) return last.copy(direction = last.direction.opposite(), far = Far.LITTLE, times = 1, until = "")

            var keep = false
            var end = false
            var until = ""
            FOREVER.find(t)?.let { keep = true; t = t.removeRange(it.range).trim() }
            if (REFUSED.containsMatchIn(t)) return null
            UNTIL.find(t)?.let { m ->
                val rest = m.groupValues[2].trim()
                val w = rest.split(' ')
                t = t.substring(0, m.range.first).trim()
                when {
                    w.size <= 5 && w.all { it in ENDS || it in WAYS || it in FILL || scrolls(it) } -> { end = true; t = "$t $rest" }
                    rest.isNotBlank() && w.size <= 6 -> until = rest
                    else -> return null
                }
            }

            var way: Direction? = null
            var strong = false // a word that can only be about scrolling, or a way said plainly
            var verb = false
            var swipe = false
            var go = false
            var more = false
            var little = false
            var pace: Pace? = null
            var times = 1
            val words = t.split(' ').filter { it.isNotBlank() }
            for ((i, raw) in words.withIndex()) {
                val w = raw.trim('-', '\'')
                val n = COUNT[w] ?: w.toIntOrNull()
                when {
                    w == "twice" -> times = 2
                    scrolls(w) -> { verb = true; strong = true }
                    SWIPE.matches(w) -> { verb = true; swipe = true; strong = true }
                    w in UP || w in DOWN || w in LEFT || w in RIGHT -> {
                        val d = when (w) { in UP -> Direction.UP; in DOWN -> Direction.DOWN; in LEFT -> Direction.LEFT; else -> Direction.RIGHT }
                        if (way != null && way != d) return null // "pataas at pababa": not one plain order
                        way = d
                        if (w in PLAIN) strong = true
                        if (w.startsWith("pinaka")) end = true
                    }
                    w in TOP -> { if (way == Direction.DOWN) return null; way = Direction.UP; end = true }
                    w in BOTTOM -> { if (way == Direction.UP) return null; way = Direction.DOWN; end = true }
                    w in ENDS -> end = true
                    w in SCHOOL -> { verb = true } // "iskul pataas": scroll, spelled by ear; counts only next to a way
                    w in GO -> go = true
                    w in KEEP -> { if (w != "tuloy" || verb || way != null || last != null) keep = true }
                    w in LITTLE -> little = true
                    w in SLOW -> pace = Pace.SLOW
                    w in FAST -> pace = Pace.FAST
                    w in MORE -> more = true
                    n != null && n in 1..30 -> { val next = words.getOrNull(i + 1); if (next in TIMES) times = n else if (n == 1 && next == "pa") more = true else return null }
                    w in TIMES || w in FILL -> Unit
                    else -> return null // it says something more, or something else
                }
            }
            // "swipe up" moves the finger up, which shows what is further down.
            if (swipe) way = way?.opposite()
            val alone = !strong && !verb
            if (alone) {
                if (words.all { it == "isa" || it == "one" || it in TIMES && it != "ulit" || it in KEEP && last?.far != Far.KEEP }) return null
                // "Right." is a yes more often than a way.
                if (!go && words.any { it in setOf("right", "left") } && last?.direction != Direction.LEFT && last?.direction != Direction.RIGHT) return null
                val vague = way != null && !(go || end || more || little || keep || pace != null)
                when {
                    // "Itaas", "ibaba", "taas" by themselves are about the volume, except right after a scroll.
                    vague && last == null && words.none { it in BARE } -> return null
                    way == null && last == null -> return null
                    way == null && !(more || little || pace != null || keep || end) -> return null
                    // "Dulo", "tuloy": only in the middle of a scroll.
                }
            }
            if (verb && !strong && way == null) return null // "iskul" alone is a school
            val d = way ?: last?.direction ?: Direction.DOWN
            val far = when {
                until.isNotBlank() -> Far.KEEP
                keep -> Far.KEEP
                end || (go && way != null && words.any { it == "sa" }) -> Far.END
                little -> Far.LITTLE
                // "Bilisan" and "pataas" while it goes on by itself: it still goes on.
                last?.far == Far.KEEP && last.until.isBlank() && times == 1 && !more -> Far.KEEP
                way == null && last != null && more -> last.far
                else -> Far.PAGE
            }
            return Motion(d, far, times, pace ?: last?.pace?.takeIf { far == Far.KEEP } ?: Pace.NORMAL, until)
        }

        /** "mag scroll", "paki i scroll": written apart, it is still one word. */
        internal fun joined(t: String): String = t.replace(APART) { it.value.trim().replace(' ', '-') + "-" }
        private val APART = Regex("(?<=^|\\s)(?:paki|mag|nag|pag|pa|i|is)(?: i)? (?=(?:i-?)?(?:scroll?|skroll?|swipe|suwipe|iskroll?))")

        /** "i-scroll", "mag-scroll", "iskrol", "scrolling": also the ways it gets spelled by ear. */
        fun scrolls(w: String): Boolean = SCROLL.matches(w)

        /** Words about scrolling that a speech model should expect. */
        val WORDS = listOf("i-scroll", "scroll", "pataas", "pababa")

        private val SCROLL = Regex("(?:paki-?|mag-?|pag-?)?(?:i-?|ini-?|mag-?|nag-?|pag-?|pa-?|nag-?i-?|mag-?i-?|auto-?|is-?|e-?)?i?-?(?:scroll?|skroll?|scrawl|escroll?|iskroll?)(?:ing|an|in|-up|-down)?")
        private val SWIPE = Regex("(?:paki-?)?(?:i-?|mag-?|pag-?|nag-?)?(?:swipe|suwipe|swayp|suwayp|swiping|flick)")
        private val SCHOOL = setOf("iskul", "iskol", "school", "i-school", "ischool", "skul", "crawl", "i-crawl", "i-roll", "roll", "control")
        private val UP = setOf("up", "upward", "upwards", "upper", "pataas", "paitaas", "pa-taas", "pa-itaas", "pataasin", "itaas", "taas", "taasan", "akyat", "umakyat", "iakyat", "i-akyat", "paakyat", "pa-akyat", "higher", "pinakataas", "pinakaitaas", "pinaka-taas", "pinaka-itaas")
        /** With "papapa" and "papaba": "pababa" in a whisper, where b sounds like p. */
        private val DOWN = setOf("down", "downward", "downwards", "pababa", "paibaba", "pa-baba", "pa-ibaba", "pababain", "ibaba", "baba", "babaan", "bumaba", "bababa", "papapa", "papaba", "pabapa", "lower", "below", "pinakababa", "pinakaibaba", "pinaka-baba", "pinaka-ibaba")
        private val LEFT = setOf("left", "pakaliwa", "kaliwa", "pa-kaliwa", "leftward")
        private val RIGHT = setOf("right", "pakanan", "kanan", "pa-kanan", "rightward")
        private val WAYS = UP + DOWN + LEFT + RIGHT
        /** These say a way and nothing else, so they are an order by themselves. */
        private val PLAIN = setOf("pataas", "paitaas", "pa-taas", "pa-itaas", "pababa", "paibaba", "pa-baba", "pa-ibaba", "papapa", "papaba", "pabapa", "paakyat", "pa-akyat", "pakaliwa", "pa-kaliwa", "pakanan", "pa-kanan", "umakyat")
        private val BARE = setOf("up", "down", "akyat", "bumaba")
        private val TOP = setOf("top", "umpisa", "simula", "beginning", "unahan")
        private val BOTTOM = setOf("bottom", "ilalim")
        private val ENDS = setOf("dulo", "end", "hangganan", "pinakadulo", "sagad", "isagad", "hanggang", "until", "till") + TOP + BOTTOM
        private val GO = setOf("go", "punta", "pumunta", "balik", "bumalik", "ibalik", "back", "jump", "return", "dalhin", "move", "galaw", "igalaw", "lipat", "ilipat")
        private val KEEP = setOf("keep", "tuloy-tuloy", "tuloytuloy", "tuluy-tuloy", "tuluytuloy", "tuloy", "ituloy", "patuloy", "ipagpatuloy", "magpatuloy", "continuous", "continuously", "continue", "nonstop", "non-stop", "auto", "automatic", "automatically", "awtomatiko")
        private val LITTLE = setOf("konti", "kaunti", "konte", "kaunte", "onti", "unti", "unti-unti", "kapiraso", "little", "bit", "slightly", "bahagya")
        private val SLOW = setOf("slow", "slower", "slowly", "mabagal", "bagalan", "bagal", "dahan-dahan", "dahan", "dahandahan", "marahan")
        private val FAST = setOf("fast", "faster", "quick", "quickly", "mabilis", "bilisan", "bilis", "dalian", "bilis-bilisan")
        private val MORE = setOf("pa", "more", "again", "ulit", "uli", "ulitin", "further", "another", "isa", "one")
        private val TIMES = setOf("beses", "times", "time", "page", "pages", "pahina", "ulit", "na")
        private val COUNT = mapOf(
            "dalawa" to 2, "dalawang" to 2, "two" to 2, "tatlo" to 3, "tatlong" to 3, "three" to 3, "apat" to 4, "four" to 4,
            "lima" to 5, "limang" to 5, "five" to 5, "anim" to 6, "six" to 6, "sampu" to 10, "sampung" to 10, "ten" to 10,
        )
        private val FILL = setOf(
            "ang", "yung", "ung", "the", "screen", "page", "pahina", "mo", "ka", "ko", "ako", "sa", "ng", "nang", "na", "to", "it", "iyan", "yan", "ito", "this", "that",
            "kang", "mong", "nga", "a", "very", "all", "way", "ay", "e", "eh", "at", "just", "me", "you", "again", "mga", "pages", "times", "beses", "list", "listahan",
            "feed", "video", "videos", "reels", "ngayon", "now", "agad", "of", "by", "part", "bahagi", "direction", "nito", "niyan", "dito", "diyan", "jan", "dyan", "doon",
        )
        /** "Hindi, pataas": the correction itself says what is wanted. */
        private val FIRST = Regex("^(?:(?:hindi|hinde|di|no|nope|mali|ay|ah|eh|ang sabi ko|sabi ko|i said|dapat|kundi|teka|wait|sandali|sige|tapos|then|now|ngayon|jarvis|kaya|pwede bang|puwede bang|pwede mo bang|puwede mo bang|pwede|puwede|can you|could you|gusto ko|i want you to|gusto kong) )+")
        private const val WAY = "(?:pa-?taas|pa-?itaas|taas|itaas|up|pa-?baba|pa-?ibaba|baba|ibaba|down|pa-?kaliwa|kaliwa|left|pa-?kanan|kanan|right)"
        private const val NOT = "(?:hindi|hinde|di|huwag|wag|not|don't|dont)(?: ka| kang| mo| mong| mag-?scroll| i-?scroll| scroll| swipe| po| sa)*"
        /** "Hindi pababa, pataas": only the second way counts; "pataas, hindi pababa": the first. */
        private val NOT_THAT = Regex("^(?:no |mali )?$NOT $WAY(?= .*\\b$WAY\\b)")
        private val THIS_NOT_THAT = Regex("^(.*\\b$WAY\\b.*) $NOT $WAY$")
        private val REFUSED = Regex("\\b(huwag|wag|huag|don't|dont|do not|never|ayoko|ayaw|stop|itigil|tigil|tumigil|hinto|ihinto|huminto)\\b(?! ako)")
        private val FOREVER = Regex("\\b(?:(?:nang |ng )?wala(?:ng)? (?:tigil|hinto|hintuan|tigilan|katapusan)|without stopping|non stop|hanggang (?:sa )?(?:sabihin|sinabi|magsabi|mag-?sabi|mag-?stop|patigilin|tumigil|sabihan)\\b.*|(?:until|till) i[ -](?:say|tell)\\b.*)$")
        private val UNTIL = Regex("\\b(hanggang|until|till)(?: sa| nasa)?(?: (?:makita|mahanap|makarating|lumabas|umabot|you see|you find|you reach|i[ -]see|we see|we reach)(?: mo| ko| natin| sa)*)?(?: ang| yung| ung| the| si)? (.+)$")
        private val TOO_FAR = Regex("^(?:sobra|sumobra|masyado(?: na| ng)?(?: malayo| mataas| mababa)?|lumampas|lampas|too far|too much|balik (?:ng |nang )?(?:konti|kaunti|onti)|ibalik (?:ng |nang )?(?:konti|kaunti)|back a (?:little|bit))(?: na| ka| mo| siya| yan)*$")
    }
}

fun Direction.opposite(): Direction = when (this) {
    Direction.UP -> Direction.DOWN
    Direction.DOWN -> Direction.UP
    Direction.LEFT -> Direction.RIGHT
    Direction.RIGHT -> Direction.LEFT
}

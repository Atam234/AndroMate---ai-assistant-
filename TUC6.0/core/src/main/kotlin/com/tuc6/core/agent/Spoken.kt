package com.tuc6.core.agent

/** What Jarvis is about to say: which language it is in, so the right voice reads it, and without signs. */
object Spoken {
    private val FILIPINO = setOf(
        "ang", "ng", "mga", "sa", "ay", "na", "nang", "ko", "mo", "ka", "ako", "ikaw", "siya", "niya", "kami", "kayo", "tayo", "natin", "namin",
        "ninyo", "nila", "sila", "akin", "iyo", "inyo", "kanya", "ito", "iyan", "iyon", "yan", "yun", "yung", "dito", "diyan", "doon", "nito",
        "hindi", "wala", "walang", "mayroon", "meron", "huwag", "kung", "kapag", "pag", "para", "pero", "dahil", "kasi", "tapos", "habang",
        "po", "opo", "oo", "ho", "naman", "lang", "lamang", "din", "rin", "muna", "pala", "yata", "daw", "raw", "ba", "nga", "si", "ni", "kay", "sina",
        "ano", "sino", "saan", "nasaan", "kailan", "bakit", "paano", "alin", "ilan", "gusto", "kailangan", "pwede", "puwede", "dapat", "ngayon",
        "bukas", "kanina", "mamaya", "salamat", "kumusta", "kamusta", "magandang", "maganda", "sige", "tapos", "isang", "bawat", "lahat", "ibang",
        "pindutin", "buksan", "tingnan", "sabihin", "hanapin", "maaari", "mas", "napaka", "ayan", "heto", "narito", "walang", "anuman",
        "ituro", "ipakita", "isara", "patayin", "buhayin", "lakasan", "hinaan", "basahin", "tawagan", "itigil", "tigil", "hinto", "ulit", "ulitin", "susunod", "balik", "ibalik",
        "pataas", "paitaas", "pababa", "paibaba", "pakaliwa", "pakanan", "magkano", "balita", "balitang", "ilaw", "liwanag", "tulungan", "gawin", "bilisan", "bagalan", "tuloy", "ituloy",
    )
    private val ENGLISH = setOf(
        "the", "is", "are", "was", "were", "to", "and", "of", "you", "your", "i", "it", "its", "in", "on", "for", "with", "can", "could", "that", "this",
        "do", "does", "did", "not", "no", "yes", "or", "be", "have", "has", "will", "would", "what", "how", "why", "where", "when", "here", "there",
        "my", "me", "we", "they", "a", "an", "if", "but", "from", "by", "as", "so", "up", "off", "am", "please", "open", "tap", "found", "done",
    )
    /** Verb forms that only Filipino has ("nagawa" is not one of the words above, "nagbukas" shows itself). */
    private val VERB = Regex("(?:nag|naka|maka|ipag|pinag|magpa|pagka|kaka|nakaka)\\p{L}{3,}")
    private val WORD = Regex("[\\p{L}'’]+")
    /** "i-on", "mag-scroll", "paki-open": a Filipino verb, whatever comes after the hyphen. */
    private val HYPHEN = Regex("\\b(?:i|ipa|ma|mag|maki|na|nag|naka|pa|pag|paki|ni|pina|ika)-\\p{L}+")
    private val SIGN = Regex("(?![°©®])[\\p{So}\\uFE0F\\u200D]")

    /** True: read it with a Filipino voice (Taglish too); false: English; null: nothing in it tells. */
    fun filipino(text: String): Boolean? {
        var fil = 0
        var eng = 0
        val low = text.lowercase()
        fil += HYPHEN.findAll(low).count()
        for (m in WORD.findAll(HYPHEN.replace(low, " "))) {
            val w = m.value
            if (w in FILIPINO || VERB.matches(w)) fil++ else if (w in ENGLISH) eng++
        }
        return if (fil == eng) null else fil > eng
    }

    /**
     * What the person who said [text] speaks, to be answered in: true Filipino, false English, null when
     * it does not tell. "Open YouTube", "scroll up" and "stop" do not: Filipinos say them too, so only a
     * whole English sentence counts as English.
     */
    fun speaks(text: String): Boolean? {
        val low = text.lowercase()
        val words = WORD.findAll(HYPHEN.replace(low, " ")).map { it.value }.toList()
        val fil = HYPHEN.findAll(low).count() + words.count { it in FILIPINO || VERB.matches(it) }
        val eng = words.count { it in ENGLISH }
        return when { fil > 0 && fil * 2 >= eng -> true; fil == 0 && words.size >= 5 && eng >= 3 -> false; else -> null }
    }

    /** An everyday word of either language, so not a name spelled by ear. */
    fun known(word: String): Boolean = word.lowercase().let { it in FILIPINO || it in ENGLISH }

    /** The answer language in the settings is Filipino, however it was typed. */
    fun wantsFilipino(language: String): Boolean = listOf("filipino", "pilipino", "tagalog", "taglish").any { it in language.lowercase() }

    /** Without the signs that are only for the eye ("⚡", "✓", "↗"): a voice reads their names aloud. */
    fun readable(text: String): String = text.replace(SIGN, " ").replace(Regex("[ \\t]{2,}"), " ").trim()
}

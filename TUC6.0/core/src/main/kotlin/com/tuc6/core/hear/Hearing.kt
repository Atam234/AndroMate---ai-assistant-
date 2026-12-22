package com.tuc6.core.hear

import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Spoken
import com.tuc6.core.agent.Wake
import com.tuc6.core.snap.Lexicon
import com.tuc6.core.snap.TextMatch

/**
 * Makes sense of what was heard. A recognizer gives several guesses and knows nothing of this
 * phone; here the guess that is an order TUC can follow wins, and a name it spelled by ear
 * ("buksan ang pesbuk", "tawagan si Jhun") becomes the app or person of that sound.
 */
object Hearing {
    /** What an order can name on this phone: its apps, and the people in its contacts. */
    class Names(val apps: List<String> = emptyList(), val people: List<String> = emptyList())

    /** The guess in [heard] (best first) that makes the most sense, with its names put right. */
    fun best(heard: List<String>, names: Names, wakeName: String = "jarvis"): String {
        val all = heard.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (all.isEmpty()) return ""
        return all.withIndex().maxByOrNull { (i, t) -> sense(t, names, wakeName) - i * 0.12f }!!.let { repair(it.value, names) }
    }

    private fun sense(text: String, names: Names, wakeName: String): Float {
        val said = Wake.command(text, wakeName)?.takeIf { it.isNotBlank() } ?: text
        val fixed = repair(said, names)
        var s = 0f
        if (QuickCommand.parse(fixed) != null) s += 0.4f
        val o = order(fixed)
        if (o != null) {
            s += 0.4f
            val pool = pool(o, names)
            if (pool.any { TextMatch.normalize(it) == TextMatch.normalize(o.name) }) s += if (fixed == said) 0.5f else 0.35f
        }
        if (Spoken.filipino(fixed) != null) s += 0.1f
        return s
    }

    /** [text] with a misheard order word and a misheard name put right; anything else is left as it was said. */
    fun repair(text: String, names: Names, how: Sound.How = Sound.How.VOICE): String {
        val t = verb(text.trim(), how)
        val o = order(t) ?: return t
        val pool = pool(o, names)
        val right = closest(o.name, pool, how) ?: return t
        return t.substring(0, o.at) + right + t.substring(o.at + o.name.length)
    }

    /**
     * The one of [pool] that sounds like [name], or null when it is there already, is an ordinary
     * word, or nothing (or more than one thing) comes close enough.
     */
    fun closest(name: String, pool: List<String>, how: Sound.How = Sound.How.VOICE): String? {
        val n = TextMatch.normalize(name)
        if (n.length < 3 || Lexicon.alternatives(n).size > 1 || n in ORDINARY) return null
        if (pool.any { val p = TextMatch.normalize(it); p == n || (n.length >= 4 && (" $p ".contains(" $n ") || p.startsWith(n))) }) return null
        val ranked = pool.distinct().map { it to Sound.likeness(n, it, how) }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        val need = when (Sound.key(n).length) { in 0..3 -> 0.94f; in 4..5 -> 0.8f; else -> 0.76f }
        val rival = ranked.drop(1).firstOrNull { Sound.key(it.first) != Sound.key(best.first) }?.second ?: 0f
        return best.first.takeIf { best.second >= need && best.second - rival >= 0.05f }
    }

    /**
     * [text] is a whole order that nothing needs to follow: "buksan ang YouTube", "i-on ang flashlight",
     * "ituro ang Wi-Fi". A message or a search can always go on, so those never are.
     */
    fun whole(text: String, names: Names): Boolean {
        val t = repair(text, names)
        fun named(n: String, pool: List<String>) = pool.any { TextMatch.normalize(it) == TextMatch.normalize(n) }
        when (val c = QuickCommand.parse(t)) {
            is QuickCommand.Text, is QuickCommand.WhatsApp, is QuickCommand.YouTube, is QuickCommand.WebSearch, is QuickCommand.Navigate,
            is QuickCommand.Alarm, is QuickCommand.Timer -> return false
            is QuickCommand.OpenApp -> return named(c.name, names.apps + SETTINGS)
            is QuickCommand.ForceStop -> return named(c.app, names.apps)
            is QuickCommand.Call -> return named(c.who, names.people)
            null -> Unit
            else -> return true
        }
        val o = order(t) ?: return false
        return o.at + o.name.length >= t.trimEnd('.', '!', '?', ' ').length && named(o.name, pool(o, names))
    }

    /**
     * A whisper was written down, but it makes no order and hardly a sentence: worth hearing once
     * more by a model that is told it is a whisper. A question in everyday words is not.
     */
    fun doubtful(text: String, names: Names): Boolean {
        val t = repair(text, names, Sound.How.WHISPER)
        if (QuickCommand.parse(t) != null) return false
        val words = t.split(Regex("[\\s,.!?…]+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return true
        val o = order(t)
        if (o != null) return pool(o, names).none { TextMatch.normalize(it) == TextMatch.normalize(o.name) } && !Spoken.known(o.name.substringBefore(' '))
        return words.count { Spoken.known(it) || TextMatch.normalize(it) in ORDERS } * 3 < words.size
    }

    // ---- the parts of an order ----------------------------------------------------------------------

    private enum class Kind { APP, PERSON }
    private class Order(val kind: Kind, val name: String, val at: Int)

    private val APP_ORDER = Regex(
        "^(?:(?:hey |ok )?jarvis,? )?(?:paki-?)?(?:buksan|bukas|open|i-?open|launch|simulan|isara|close|i-?close|patayin|force stop|ituro|ipakita|hanapin|nasaan|asan|nasan|saan|show me|show|where is|where's|find|point to|pumunta sa|punta sa|go to)" +
            "(?: mo| nga| po| sa akin| kung nasaan)*(?: ang| yung| ung| the| my| app na| app)* ", RegexOption.IGNORE_CASE,
    )
    private val PERSON_ORDER = Regex(
        "^(?:(?:hey |ok )?jarvis,? )?(?:paki-?)?(?:tawagan|tawagin|call|i-?call|text|i-?text|itext|message|i-?message|imessage|padalhan|mag-?text kay|mag-?text sa)(?: mo| nga| po)*(?: ng (?:text|message|mensahe))?(?: si| kay| sina| my| ang)* ",
        RegexOption.IGNORE_CASE,
    )
    /** Where the name ends: a second part of the order, or the words of the message. */
    private val END = Regex("[:,.!?]| (?:at|tapos|saka|and|then|na|that|saying|ng|sabihin|po|please|sa screen|on the screen)(?: |$)", RegexOption.IGNORE_CASE)

    private fun order(t: String): Order? {
        PERSON_ORDER.find(t)?.let { m -> return part(t, m.range.last + 1, Kind.PERSON) }
        APP_ORDER.find(t)?.let { m -> return part(t, m.range.last + 1, Kind.APP) }
        return null
    }

    private fun part(t: String, at: Int, kind: Kind): Order? {
        val name = t.substring(at).let { rest -> END.find(rest)?.let { rest.substring(0, it.range.first) } ?: rest }.trimEnd()
        return if (name.isBlank() || name.split(' ').size > 4) null else Order(kind, name, at)
    }

    private fun pool(o: Order, names: Names) = if (o.kind == Kind.PERSON) names.people else names.apps + SETTINGS

    /** Settings and controls people name by voice, spelled the way the screens do. */
    val SETTINGS = listOf(
        "Wi-Fi", "Bluetooth", "Settings", "Flashlight", "Hotspot", "Airplane mode", "Dark mode", "Battery saver", "Brightness", "Volume",
        "Location", "Notifications", "Mobile data", "Display", "Storage",
    )

    /** The order words themselves, for a speech model that takes a list of words to expect. */
    val WORDS = listOf("Jarvis", "buksan", "ituro", "isara", "patayin", "i-on", "i-off", "tawagan", "basahin", "hanapin", "i-scroll", "pataas", "pababa", "stop", "tigil", "tama na")

    /** What a speech model is told to expect. It takes a hundred at most, so the order words go first and the apps fill the rest. */
    fun vocabulary(apps: List<String>): List<String> = (WORDS + SETTINGS + apps).distinct().take(100)

    /** The first word, when it is an order word spelled by ear ("boksan", "etoro"). */
    private fun verb(t: String, how: Sound.How): String {
        val first = t.substringBefore(' ')
        val w = TextMatch.normalize(first)
        if (first.length == t.length || w.length < 4 || w.removePrefix("i ") in ORDERS || w in ORDERS || Spoken.known(w)) return t
        val best = ORDERS.map { it to Sound.likeness(w, it, how) }.maxByOrNull { it.second } ?: return t
        return if (best.second >= 0.86f) best.first + t.substring(first.length) else t
    }

    private val ORDERS = listOf(
        "buksan", "ituro", "ipakita", "tawagan", "patayin", "isara", "basahin", "hanapin", "nasaan", "lakasan", "hinaan", "pindutin",
        "patugtugin", "isa-isahin", "pakibuksan", "pakituro", "pakibasa", "open", "close", "call", "search", "show",
    )
    /** Things in the house or on the page, never a badly heard app. */
    private val ORDINARY = setOf(
        "ito", "iyan", "yan", "iyon", "yun", "this", "that", "pinto", "ilaw", "bintana", "tv", "aircon", "mga", "lahat", "all", "screen",
        "phone", "link", "file", "chat", "button", "menu", "sagot", "answer", "arrow", "camera", "kamera",
    )
}

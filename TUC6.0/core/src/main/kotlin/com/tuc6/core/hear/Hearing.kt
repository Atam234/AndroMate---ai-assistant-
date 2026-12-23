package com.tuc6.core.hear

import com.tuc6.core.agent.Own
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
    /**
     * What an order can name on this phone: its apps, and the people in its contacts. [learned]: how
     * this person's way of saying a name was written down before, and which name they then picked.
     */
    class Names(val apps: List<String> = emptyList(), val people: List<String> = emptyList(), val learned: Map<String, String> = emptyMap())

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
        val right = taught(o, pool, names) ?: own(o, names) ?: closest(o.name, pool, how) ?: return t
        return t.substring(0, o.at) + right + t.substring(o.at + o.name.length)
    }

    /** The name this person picked the last time it was written down like this. */
    private fun taught(o: Order, pool: List<String>, names: Names): String? =
        names.learned[TextMatch.normalize(o.name)]?.takeIf { it in pool && pool.none { p -> TextMatch.normalize(p) == TextMatch.normalize(o.name) } }

    /** "Buksan ang layb": TUC's own Live, unless an app has just that name. */
    private fun own(o: Order, names: Names): String? =
        if (!o.opens || names.apps.any { TextMatch.normalize(it) == TextMatch.normalize(o.name) }) null else Own.heardAs(o.name)?.title

    /**
     * The one of [pool] that sounds like [name], or null when it is there already, is an ordinary
     * word, or nothing (or more than one thing) comes close enough.
     */
    fun closest(name: String, pool: List<String>, how: Sound.How = Sound.How.VOICE): String? {
        val n = TextMatch.normalize(name)
        if (n.length < 3 || Lexicon.alternatives(n).size > 1 || n in ORDINARY) return null
        if (pool.any { val p = TextMatch.normalize(it); p == n || (n.length >= 4 && (" $p ".contains(" $n ") || p.startsWith(n))) }) return null
        val ranked = pool.distinct().map { it to Own.likeness(n, it, how) }.sortedByDescending { it.second }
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
            is QuickCommand.OpenApp -> return named(c.name, names.apps + OWN + SETTINGS)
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

    // ---- when it is not sure which name was said --------------------------------------------------------

    /**
     * The names on this phone that [name] may have been, best first and three at most; none when it is
     * one of them already, or an ordinary word. For asking, never for guessing.
     */
    fun near(name: String, names: Names, how: Sound.How = Sound.How.VOICE): List<String> {
        val n = TextMatch.normalize(name)
        val words = n.split(' ')
        val pool = (OWN + names.apps + SETTINGS).distinct()
        if (!strange(n, words, pool)) return emptyList()
        Own.heardAs(n)?.let { return listOf(it.title) }
        // A phrase is more often a thing on the screen ("ang unang video") than a badly heard app.
        val need = if (words.size > 1) 0.74f else 0.7f
        val ranked = pool.map { it to Own.likeness(n, it, how) }.sortedByDescending { it.second }
        val best = ranked.firstOrNull()?.second ?: return emptyList()
        return ranked.takeWhile { it.second >= maxOf(need, best - 0.2f) }.map { it.first }.distinctBy { TextMatch.normalize(it) }.take(3)
    }

    /** [n], of these [words], is none of [pool] and no everyday word either. */
    private fun strange(n: String, words: List<String>, pool: List<String>) =
        n.length >= 2 && words.size <= 3 && n !in ORDINARY && Lexicon.alternatives(n).size <= 1 && words.none { Spoken.known(it) || it in ORDINARY || it in KINDS } && !on(n, pool)

    /** [text] opens or closes something, and nothing here has that name: worth hearing once more before anybody is asked. */
    fun unsure(text: String, names: Names, how: Sound.How = Sound.How.VOICE): Boolean {
        val o = order(repair(text, names, how))?.takeIf { it.opens } ?: return false
        val n = TextMatch.normalize(o.name)
        return strange(n, n.split(' '), OWN + names.apps + SETTINGS)
    }

    /** What to ask when [name] was said and something else was made of it, [offered]: as the phone spells them, only what is there. */
    fun options(name: String, offered: String, names: Names, how: Sound.How = Sound.How.VOICE): List<String> {
        val there = (OWN + names.apps).firstOrNull { TextMatch.normalize(it) == TextMatch.normalize(offered) } ?: names.apps.firstOrNull { on(offered, listOf(it)) }
        return (near(name, names, how).take(2) + listOfNotNull(there)).distinct()
    }

    /** [name] is one of [pool], or plainly a part of one ("insta", "play store"). */
    fun on(name: String, pool: List<String>): Boolean {
        val n = NICKNAMES[TextMatch.normalize(name)] ?: TextMatch.normalize(name)
        return pool.any { val p = TextMatch.normalize(it); p == n || " $p ".contains(" $n ") || n.length >= 4 && p.startsWith(n) || p.length >= 4 && " $n ".contains(" $p ") }
    }

    /**
     * The AI wants to open or close [app] after [said]. The name in [said] when it is another one ("live"
     * and Loklok): then it only guessed. Null when it fits, or when [said] names no app but tells which
     * ("ang browser", "yung kanina").
     */
    fun misfit(said: String, app: String, how: Sound.How = Sound.How.VOICE): String? {
        val o = order(verb(said.trim(), how)) ?: return null
        if (o.kind != Kind.APP) return null
        val n = TextMatch.normalize(o.name)
        val words = n.split(' ')
        if (n.isEmpty() || words.size > 3 || words.any { it in KINDS || it in ORDINARY || Spoken.known(it) } || on(n, listOf(app))) return null
        return o.name.takeIf { Own.likeness(n, app, how) < FITS }
    }

    /**
     * The same sound was written down twice, as [a] and as [b], and the two name different things: what
     * may have been meant, for asking. Empty when they agree, or are no such orders.
     */
    fun torn(a: String, b: String, names: Names, how: Sound.How = Sound.How.VOICE): List<String> {
        val x = order(repair(a, names, how)) ?: return emptyList()
        val y = order(repair(b, names, how)) ?: return emptyList()
        if (!x.opens || !y.opens) return emptyList()
        val pool = OWN + names.apps + SETTINGS
        val p = TextMatch.normalize(x.name)
        val q = TextMatch.normalize(y.name)
        if (p == q || on(p, listOf(q)) || on(q, listOf(p)) || Own.likeness(p, y.name, how) >= AGREE || p.split(' ').any { Spoken.known(it) } || !on(q, pool)) return emptyList()
        return ((if (on(p, pool)) listOf(x.name) else near(x.name, names, how)) + y.name).distinctBy { TextMatch.normalize(it) }.take(3)
    }

    /** Which of [options] is meant by [said] ("Live", "yung una", "buksan ang layb"); null when it is none of them. */
    fun pick(said: String, options: List<String>, how: Sound.How = Sound.How.VOICE): String? {
        val t = TextMatch.normalize(order(verb(said.trim(), how))?.name ?: said).replace(Regex("\\b(?:yung|ung|ang|si|po|the|jarvis|please|nga|na|lang|app|yun|oo|opo|sige|yes)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return options.singleOrNull()?.takeIf { TextMatch.normalize(said).split(' ').any { w -> w in setOf("oo", "opo", "sige", "yes", "yun") } }
        ORDINALS.indexOfFirst { t in it }.takeIf { it >= 0 }?.let { return options.getOrNull(it) }
        options.firstOrNull { TextMatch.normalize(it) == t }?.let { return it }
        Own.heardAs(t)?.title?.takeIf { it in options }?.let { return it }
        val ranked = options.map { it to Own.likeness(t, it, how) }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        return best.first.takeIf { t.split(' ').size <= 3 && best.second >= 0.6f && best.second - (ranked.getOrNull(1)?.second ?: 0f) >= 0.08f }
    }
    private val ORDINALS = listOf(
        setOf("una", "unang", "first", "first one", "isa", "1", "one", "number one", "nauna"), setOf("pangalawa", "ikalawa", "pangalwa", "second", "second one", "2", "dalawa", "two", "number two"),
        setOf("pangatlo", "ikatlo", "third", "third one", "3", "tatlo", "three", "number three", "huli", "last", "last one"),
    )

    /**
     * [heard] is what a helper answers, not what someone orders: "Oo, bubuksan ko ang Loklok". A model
     * that was to write down the words replied to them instead, so nobody said this.
     */
    fun isReply(heard: String): Boolean = REPLY.containsMatchIn(heard.trim().lowercase().replace('’', '\''))
    private val REPLY = Regex(
        "^(?:(?:ok(?:ay)?|sige|sure|got it|alright|opo|oo|yes|yeah|of course|certainly|jarvis)(?: po| na| sir| ma'am)?[,.! ]+)*" +
            "(?:(?:bubuksan|bubuksan na|isasara|ituturo|ipapakita|tatawagan|papatayin|bubuhayin|i-?o-?on|i-?o-?off|io-?on|io-?off|sisimulan|ititigil|lalakasan|hihinaan|babasahin|hahanapin|ipe-?play|i-?se-?search|ise-?search|" +
            "gagawin|binubuksan|isinasara|sinisimulan|pinapatay|binuksan|isinara|sinimulan)(?: na| po)* (?:ko|namin)\\b|" +
            "(?:i'll|i will|i'm going to|i am going to|let me) (?:now )?(?:open|close|turn|start|show|point|call|scroll|search|look|play|do |read|launch)|(?:i'm|i am) (?:now )?(?:opening|closing|turning|starting|showing|launching|scrolling)|" +
            "(?:opening|closing|launching|turning (?:on|off)|starting) (?!hours?|time|soon|ceremony)\\S+(?: \\S+){0,2}[.!… ]*$)",
    )

    // ---- the parts of an order ----------------------------------------------------------------------

    private enum class Kind { APP, PERSON }
    /** [opens]: something is to be opened or closed, not shown. */
    private class Order(val kind: Kind, val name: String, val at: Int, val opens: Boolean = false)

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
        APP_ORDER.find(t)?.let { m -> return part(t, m.range.last + 1, Kind.APP, SHOWN.containsMatchIn(m.value).not()) }
        return null
    }

    private val SHOWN = Regex("\\b(?:ituro|pakituro|ipakita|pakipakita|hanapin|nasaan|asan|nasan|saan|show|where|where's|find|point)\\b", RegexOption.IGNORE_CASE)

    private fun part(t: String, at: Int, kind: Kind, opens: Boolean = false): Order? {
        val name = t.substring(at).let { rest -> END.find(rest)?.let { rest.substring(0, it.range.first) } ?: rest }.trimEnd()
        return if (name.isBlank() || name.split(' ').size > 4) null else Order(kind, name, at, opens)
    }

    private fun pool(o: Order, names: Names) = if (o.kind == Kind.PERSON) names.people else if (o.opens) OWN + names.apps + SETTINGS else names.apps + SETTINGS

    /** TUC's own parts: before any app. */
    private val OWN = Own.entries.map { it.title }

    /** What people call an app, and what is written under it. */
    val NICKNAMES = mapOf(
        "fb" to "facebook", "ig" to "instagram", "insta" to "instagram", "yt" to "youtube", "playstore" to "play store", "setting" to "settings", "kamera" to "camera", "orasan" to "clock",
        "kalkulator" to "calculator", "mensahe" to "messages", "telepono" to "phone", "litrato" to "gallery", "mga litrato" to "gallery",
    )
    /** Words that tell what kind of app is wanted, or which of them: the AI may well know one. */
    private val KINDS = setOf(
        "app", "apps", "browser", "internet", "web", "website", "music", "musika", "kanta", "video", "videos", "email", "mail", "bank", "bangko", "banking", "camera", "kamera", "sms", "text", "texts", "tawag", "mapa", "map",
        "laro", "game", "games", "notes", "note", "kalendaryo", "calendar", "files", "file", "photos", "pictures", "litrato", "larawan", "gallery", "radio", "balita", "news", "weather", "panahon", "store", "shopping", "pelikula",
        "movie", "movies", "sine", "chat", "chats", "unang", "pangalawang", "huling", "last", "first", "second", "latest", "bago", "bagong", "luma", "pang", "calculator", "clock", "alarm", "messages", "message", "mensahe", "phone",
        "contacts", "search", "home", "profile", "menu", "tab", "page", "folder", "download", "downloads", "item", "post", "comment", "comments", "notification", "notifications",
    )
    private const val FITS = 0.62f
    private const val AGREE = 0.45f

    /** Settings and controls people name by voice, spelled the way the screens do. */
    val SETTINGS = listOf(
        "Wi-Fi", "Bluetooth", "Settings", "Flashlight", "Hotspot", "Airplane mode", "Dark mode", "Battery saver", "Brightness", "Volume",
        "Location", "Notifications", "Mobile data", "Display", "Storage",
    )

    /** The order words themselves, for a speech model that takes a list of words to expect. */
    val WORDS = listOf(
        "Jarvis", "buksan", "buksan ang live", "Live", "mag-live", "ituro", "isara", "patayin", "i-on", "i-off", "tawagan", "basahin", "hanapin", "i-scroll", "pataas", "pababa", "stop", "tigil", "tama na", "camera",
    )

    /**
     * What a speech model is told to expect: the order words, and [options] when one of a few was asked
     * for. Never the apps of this phone: a list of names pulls every unclear word toward one of them
     * ("live" became Loklok). It writes a name the way it sounds, and [repair] finds the app of that sound.
     */
    fun vocabulary(options: List<String> = emptyList()): List<String> = (options + WORDS + SETTINGS).distinct().take(100)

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

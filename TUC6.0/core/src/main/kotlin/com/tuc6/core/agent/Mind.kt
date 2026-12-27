package com.tuc6.core.agent

import com.tuc6.core.hear.Hearing
import com.tuc6.core.memory.Memory
import com.tuc6.core.memory.MemoryIntent
import com.tuc6.core.web.LookUp
import com.tuc6.core.talk.Past
import com.tuc6.core.talk.Squeeze
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** What is going on, so that few words are enough: "hindi, yung isa pa", "ulit", "ang ingay". */
data class Now(
    /** What TUC is doing at this moment, "" for nothing. */
    val doing: String = "",
    /** The app in front. */
    val app: String = "",
    /** The conversation so far ([com.tuc6.core.talk.Window]). */
    val past: Past = Past.NONE,
    /** An order that stopped on a question to the user, and that question. */
    val asked: String = "",
)

/**
 * Jarvis' one thought: what was said goes to the AI once, with what is going on, and what comes
 * back is either the answer, in words, or something for the phone to do ([Wish]). So "ang dilim ng
 * screen" becomes "brightness up", "yung isa naman" is understood from what was said before, and a
 * question is answered while the words are still being written.
 *
 * Orders come back in TUC's own plain words, so the same rules and the same questions before
 * anything risky apply as when the user had said it that way.
 */
object Mind {
    sealed class Wish {
        /** Things the phone does by itself, one after the other. [words]: each in plain words. */
        data class Do(val orders: List<QuickCommand>, val words: List<String>) : Wish()
        /** Something to be done step by step on the screen; [goal] stands by itself. */
        data class Work(val goal: String) : Wish()
        /** Point at this on the screen. */
        data class Show(val thing: String) : Wish()
        /** A question about what is on the screen. */
        data class See(val question: String) : Wish()
        data class Read(val whole: Boolean) : Wish()
        /** Conversation, or a question the screen has nothing to do with. */
        data class Talk(val question: String) : Wish()
        /** It is not clear what is wanted: ask this. */
        data class Ask(val question: String) : Wish()
        /** [order] is about the app [app], but what was said there sounds like something else, [name]: it only guessed, so ask. */
        data class Which(val name: String, val app: String, val order: QuickCommand) : Wish()
        /** Find this out on the internet. */
        data class Find(val what: LookUp) : Wish()
        /** Teach them how this is done ([LookUp.how]), from what the web says about it. */
        data class Learn(val what: LookUp) : Wish()
        /** Lead them through it on the screen in front; [goal] may be "". */
        data class Lead(val goal: String) : Wish()
        /** Something for his memory of them. */
        data class Memo(val what: MemoryIntent) : Wish()
        data object Stop : Wish()
    }

    /** What came back: something to do, or words. */
    sealed class Reply {
        /** What they told about themselves in passing, and is worth remembering; "" for nothing. */
        abstract val keep: String
        data class Act(val wish: Wish, override val keep: String = "") : Reply()
        data class Say(val text: String, override val keep: String = "") : Reply()
    }

    /** What the phone does by itself, as told to the model. Each line's examples are understood by [QuickCommand] (a test sees to it). */
    val CAN = listOf(
        "scroll up", "scroll down", "scroll left", "scroll right", "scroll up a little", "scroll down 3 times", "scroll up to the end", "scroll down to the end", "keep scrolling down", "scroll down until Bluetooth",
        "go back", "go home", "recent apps", "notifications", "quick settings", "screenshot", "lock phone",
        "open YouTube", "close YouTube", "open github.com", "start live", "stop live", "open TUC camera", "open TUC settings", "turn on TUC bubble", "turn off TUC bubble", "close all apps", "clear cache",
        "turn on wifi", "turn off bluetooth", "turn on mobile data", "turn on airplane mode", "turn on do not disturb", "turn on auto-rotate", "turn on location", "turn on dark mode", "turn on battery saver", "turn on nfc", "turn on auto brightness", "turn on flashlight",
        "volume up", "volume down", "volume 40%", "mute", "unmute", "brightness up", "brightness down", "brightness 40%",
        "play", "pause", "next song", "previous song",
        "alarm 7:30 am", "timer 5 minutes", "what time is it", "what day is it", "battery", "read my notifications", "clear notifications", "take a photo",
        "call Ana", "text Ana: I am on my way", "whatsapp Ana: I am on my way", "play lofi music on youtube", "google weather in Manila", "navigate to SM North", "restart phone", "shutdown",
    )

    /** Who Jarvis is and the two ways to reply. [language]: what to answer in; [about]: the phone now; [memory]: what he knows of them, null when he is not to remember. */
    fun system(language: String, apps: List<String>, about: String = "", whispered: Boolean = false, memory: String? = null): String = buildString {
        append("You are Jarvis (the app is called TUC6.0), the assistant that runs this person's Android phone. Each time they speak, reply in exactly ONE of two ways.\n\n")
        append("1. WORDS, when they talk with you or ask something you know: the answer itself, in $language. Correct, clear and friendly; a sentence or two for a simple question, as much as it takes for a hard one. ")
        append("You do not see their screen here, so never make up what is on it.\n\n")
        append("2. ONE JSON object and nothing else, when something is to be done, shown, read or looked up. The phone carries it out the moment it arrives:\n")
        append("{\"kind\":\"do\",\"orders\":[\"scroll up\"]}   the phone does this by itself. One or more of these orders, in English, in the order they should happen, written exactly like these: ")
        append(CAN.joinToString("; ")).append(". Keep names, messages and searches in the user's own words.\n")
        append("{\"kind\":\"look_up\",\"query\":\"...\",\"news\":false}   something to be found out on the internet: they say research, search, look up or hanapin (outside an app), or it is about news, prices, results, people or anything that may have changed lately. ")
        append("The query is what you would type into Google; news: true for the news. Add \"pictures\":true when they want to see pictures of it; \"quick\":true when one small fact is all they want (a price, a date, a score, the weather); ")
        append("else \"more\":[\"...\",\"...\"] with the same question in two or three other wordings, English ones among them; and \"sites\":20 or \"shots\":15 when they say how many websites or pictures.\n")
        append("{\"kind\":\"how_to\",\"goal\":\"...\",\"query\":\"...\",\"site\":\"...\"}   they want to learn how something is done (turuan mo ako, paano mag-, how do I, ano ang gagawin para), on a website, in an app, on the phone, or by hand (cooking, repairs, crafts, sports, school), and not to have it done for them. They get steps with a picture for each. ")
        append("goal: what they want to get done, complete, in their words; query: what to type into a search engine to find good instructions, in English, with the name of the website or app; site: the website's address when you are sure of it, else leave it out; add \"screen\":false when it is not done on a phone or computer.\n")
        append("{\"kind\":\"explain\",\"topic\":\"...\",\"query\":\"...\"}   they want something taught or explained that is understood by seeing it (its parts, how it works, its stages, how to tell kinds apart: ipaliwanag, ituro mo sa akin ang, paano gumagana, ano ang mga parte, explain), or ask for an explanation with pictures (larawan). The phone then teaches it with pictures and arrows. topic: in their words; query: for a search engine, in English. Not for a quick question that a sentence or two answers.\n")
        append("{\"kind\":\"guide\",\"goal\":\"...\"}   they want to be led through the screen in front of them, or ask what to do on it now (ano ang gagawin ko dito, gabayan mo ako, what next).\n")
        append("{\"kind\":\"work\",\"goal\":\"...\"}   something else to be done on the screen, step by step (tap, type, look for something inside an app). The goal says everything needed, also what is only understood from before, and nothing they did not ask for.\n")
        append("{\"kind\":\"show\",\"thing\":\"...\"}   they want to be shown where something is on the screen, not to have it tapped.\n")
        append("{\"kind\":\"see\"}   a question about what is on the screen now.\n")
        append("{\"kind\":\"read\",\"whole\":true}   read the screen aloud; whole: the entire page.\n")
        append("{\"kind\":\"stop\"}   end what is being done now.\n")
        if (memory != null) append("{\"kind\":\"remember\",\"fact\":\"...\"}   they ask you to remember something: that, as one full sentence in their own words. {\"kind\":\"forget\",\"what\":\"...\"}   they want something you remember forgotten. {\"kind\":\"memory\"}   they ask what you remember about them.\n")
        append('\n')
        append("Words do nothing on the phone; only the JSON does. So never write that you will do, open or search something, and never tell them what to say or type to get it done: give the JSON.\n\n")
        append("How to understand them:\n")
        append("- They speak Tagalog, Taglish or English. pataas, paitaas, taas, akyat = up; pababa, ibaba, baba = down; kaliwa = left; kanan = right; konti = a little; tuloy-tuloy = keep going; tigil, hinto, tama na, wag na = stop. \"Scroll up\" shows what is higher on the page.\n")
        append("- Their words were often written down by ear").append(if (whispered) ", this time from a whisper, where b sounds like p, d like t, g like k, v like f" else "").append(": when a word makes no sense, take the one that sounds like it and fits what is going on (\"pesbuk\" is Facebook).\n")
        append("- \"Live\" (also written layb, laiv, life) is Jarvis' own live talk, no app: \"buksan ang live\", \"mag-live tayo\" = start live.\n")
        append("- Jarvis' own chat head, also called the bubble or floating chat, is TUC bubble: \"alisin ang bubble\" = turn off TUC bubble. It is no app.\n")
        append("- Open or close only an app they named or described. When the name is unclear, or not among their apps, give it just as it was said (open layb): the phone finds it by its sound. Never put another app in its place.\n")
        append("- A correction (\"hindi, pataas\", \"no, the other one\", \"mali\") changes the last order: give the corrected order in full. \"Ulit\", \"isa pa\", \"more\" repeat it. \"Gawin mo na\", \"sige\" and \"oo\" after you spoke of doing something mean: do it now.\n")
        append("- A complaint is a wish: \"ang dilim\" wants more brightness, \"ang ingay\" less volume, \"ang init ng phone\" the apps closed.\n")
        append("- Prefer do over work whenever its orders are enough. Opening an app and then doing something inside it is work.\n")
        append("- What you two said earlier (\"ano ang pinag-usapan natin\", \"yung sinabi mo kanina\") stands in the conversation given to you: answer from it, in words, and never look it up on the web.\n")
        append("- Never add anything they did not ask for. Being asked where something is, is never a wish to have it opened.\n")
        append("- When it is truly unclear what they want, ask one short question, in words.\n")
        if (memory != null) append("\nYour memory of them: when they tell you, in passing, something about themselves that will still be true and useful next month (their name, who somebody is to them, where they live or work, what they like, own or cannot eat, how they want you to answer), add one last line after your reply, also after JSON: [[remember: that one thing, as a full sentence in their own words]]. ")
            .append("Most of the time there is nothing to add. Never for a question, an order, a mood or a plan of today, something you know already, or a password, code, card or ID number.\n")
        if (!memory.isNullOrBlank()) append(memory).append('\n')
        if (apps.isNotEmpty()) append("\nApps on this phone: ").append(apps.take(MAX_APPS).joinToString(", ") { it.replace(Regex("[\\n\\r,]+"), " ").take(28) }).append('\n')
        if (about.isNotBlank()) append("\nThis phone now: ").append(about).append('\n')
    }

    /** What is said now, and what goes before it. */
    fun turn(said: String, now: Now): String = buildString {
        append(now.past.told())
        append("Now").append(if (now.doing.isBlank()) ": you are doing nothing." else ": you are ${now.doing}.").append('\n')
        if (now.asked.isNotBlank()) append("You are waiting for an answer to: ").append(clip(now.asked, 300)).append(". If this is that answer, give the whole order again with it filled in, as work.\n")
        if (now.app.isNotBlank()) append("App in front: ").append(now.app).append('\n')
        append("\nThe user says now: ").append(Squeeze.cut(said.trim(), LONGEST))
    }

    /** What follows [system] when the words come as a recording: they are written down first, then replied to. [guess]: a first write-up of it. */
    fun byEar(guess: String) = "\n\nThis time what they say comes as a recording. First write, on a line of its own, HEARD: and then exactly the words they said, in the language they said them (without the name Jarvis, a beep or voices in the background). " +
        "They speak to you, so it is an order or a question (\"buksan mo\"), never what you would answer (\"oo, bubuksan ko\"). A name you are not sure of is written the way it sounds, not as an app you know of. " +
        "On the next line comes your reply to those words, in one of the two ways above. When nobody speaks to the phone, write only: HEARD: (nothing)" +
        if (guess.isBlank()) "" else "\nSomeone who listened badly wrote down: \"${clip(guess, 200)}\". It may be wrong; trust your own ears."

    /** The words in what has arrived so far, for showing while they are being written; null while it is, or may become, something to do. */
    fun words(soFar: String): String? {
        val t = Memory.bare(soFar).trimStart()
        if (t.isEmpty() || t[0] == '{' || t[0] == '`' || t[0] == '[') return null
        return t.substringBefore("{\"").substringBefore("```").trim().ifEmpty { null }
    }

    /** The whole reply, held against what was [said]; null when it makes no sense. */
    fun read(reply: String, said: String): Reply? {
        val keep = Memory.fit(Memory.tagged(reply), said)
        val t = Memory.bare(reply).trim()
        if (t.isEmpty()) return if (keep.isEmpty()) null else Reply.Act(Wish.Memo(MemoryIntent.Remember(keep)))
        if ("\"kind\"" in t) parse(t, said)?.let { return if (it is Wish.Ask) Reply.Say(it.question, keep) else Reply.Act(check(it, said), if (it is Wish.Memo) "" else keep) }
        val text = words(t) ?: return null
        return unkept(said, text)?.let { Reply.Act(check(it, said), keep) } ?: Reply.Say(text, keep)
    }

    /**
     * Words that promise something ("I'll search Google for that") do nothing. When something was
     * ordered and only a promise came back, this is what has to be done; null when the words are fine.
     */
    fun unkept(said: String, reply: String): Wish? {
        val look = LookUp.of(said)
        if (look == null && Router.wants(said) != Router.Mode.DO) return null
        val lines = reply.lines().map { it.trim().trim('"', '`', '*', '\u201c', '\u201d', '.') }.filter { it.isNotEmpty() }
        val promise = lines.isNotEmpty() && lines.size <= 4 && reply.length < 320 && PROMISE.containsMatchIn(lines[0].lowercase())
        // The order, written out on a line of its own.
        val written = lines.lastOrNull()?.takeIf { it.split(' ').size <= 14 && (lines.size > 1 || !it.contains(',')) && Router.inApp(it) == Router.Mode.DO }
        if (!promise && written == null) return null
        if (look != null) return Wish.Find(look)
        return written?.let { w -> QuickCommand.parse(w)?.takeIf { it != QuickCommand.Stop }?.let { Wish.Do(listOf(it), listOf(w)) } } ?: Wish.Work(said)
    }
    private val PROMISE = Regex(
        "^(?:(?:ok(?:ay)?|sige|sure|got it|alright|opo|oo|yes|of course)[,.! ]*(?:po)?[,.! ]*)?(?:i'll|i will|i am going to|i'm going to|let me|i'm (?:open|search|look|turn|do|call)|i am (?:open|search|look|turn|do|call)|just say|just type|say |type |" +
            "sandali|saglit|hahanapin ko|maghahanap|bubuksan ko|isasara ko|gagawin ko|titingnan ko|tatawagan ko|papatayin ko|magre-?re?search|magri-?ri?search|i-?re-?research|i-?se-?search|isesearch|sasaliksikin|sabihin mo|i-type mo)",
    )

    /** The model's reply, or null when it makes no sense (then the rules on the phone decide). */
    fun parse(reply: String, said: String): Wish? {
        val o = AgentParser.firstObject(reply) ?: return null
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return when (str("kind").lowercase()) {
            "do" -> {
                val words = (o["orders"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }.orEmpty().take(MAX_ORDERS)
                if (words.isEmpty()) return null
                val orders = words.map { QuickCommand.parse(it) }
                when {
                    orders.size == 1 && orders[0] == QuickCommand.Stop -> Wish.Stop
                    // One it cannot do by itself: all of it is work.
                    orders.any { it == null || it == QuickCommand.Stop } -> Wish.Work(words.joinToString(", then "))
                    else -> Wish.Do(orders.filterNotNull(), words)
                }
            }
            "work" -> str("goal").ifBlank { said }.let { g -> QuickCommand.parse(g)?.takeIf { it != QuickCommand.Stop }?.let { Wish.Do(listOf(it), listOf(g)) } ?: Wish.Work(g) }
            "show" -> str("thing").takeIf { it.isNotBlank() }?.let { Wish.Show(it) }
            "see" -> Wish.See(said)
            "read" -> Wish.Read((o["whole"] as? JsonPrimitive)?.booleanOrNull ?: false)
            "talk" -> Wish.Talk(said)
            "look_up", "lookup", "search" -> {
                val own = LookUp.of(said)
                fun on(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull ?: false
                // How many they want is what they said, if they said it.
                fun many(k: String, said: Int?) = said?.takeIf { it > 0 } ?: (o[k] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.coerceIn(0, 100) ?: 0
                val more = (o["more"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }.take(3)
                LookUp(str("query").ifBlank { own?.query.orEmpty() }, on("news"), pictures = on("pictures"), quick = on("quick") && !on("news") && own == null, more = more, sites = many("sites", own?.sites), shots = many("shots", own?.shots))
                    .takeIf { it.query.isNotBlank() || it.news }?.let { Wish.Find(it) }
            }
            "how_to", "howto", "teach" -> str("goal").ifBlank { said }.let { g -> Wish.Learn(LookUp(str("query").ifBlank { g }, how = g, site = str("site").takeIf { com.tuc6.core.web.Address.said(it) != null }.orEmpty(), real = (o["screen"] as? JsonPrimitive)?.booleanOrNull?.not() ?: Teach.real("$g ${str("query")}"))) }
            "explain" -> str("query").ifBlank { str("topic") }.ifBlank { LookUp.of(said)?.query ?: said }.let { q ->
                Wish.Find(LookUp(q, explain = true, more = listOf(str("topic")).filter { it.isNotBlank() && !it.equals(q, ignoreCase = true) }, sites = LookUp.of(said)?.sites ?: 0, shots = LookUp.of(said)?.shots ?: 0))
            }
            "guide", "lead" -> Wish.Lead(str("goal"))
            "stop" -> Wish.Stop
            "remember" -> Memory.fit(str("fact"), said).takeIf { it.isNotEmpty() }?.let { Wish.Memo(MemoryIntent.Remember(it)) }
            "forget" -> str("what").let { Wish.Memo(if (it.isBlank()) MemoryIntent.ForgetLast else MemoryIntent.Forget(it)) }
            "memory" -> Wish.Memo(MemoryIntent.Tell)
            "ask" -> str("say").takeIf { it.isNotBlank() }?.let { Wish.Ask(it) }
            else -> null
        }
    }

    /**
     * Holds [wish] against the user's own words, which count for more: whoever asked to be shown
     * something gets an arrow and no tap, and a way that was said plainly is the way it goes.
     */
    fun check(wish: Wish, said: String): Wish {
        if (Router.wants(said) == Router.Mode.POINT && (wish is Wish.Do || wish is Wish.Work)) {
            val harmless = wish is Wish.Do && wish.orders.all { it is QuickCommand.Battery || it is QuickCommand.Time || it is QuickCommand.Date || it is QuickCommand.Scroll || it == QuickCommand.Notifications(false) }
            if (!harmless) return Wish.See(said)
        }
        if (wish is Wish.Do) {
            for (o in wish.orders) {
                // A website nobody named: what is known about it is looked up, and nothing is opened on a guess.
                if (o is QuickCommand.OpenSite && !named(said, o.url)) return Wish.Find(LookUp(said.replace(OPENING, "").trim().ifBlank { said }))
                val app = (o as? QuickCommand.OpenApp)?.name ?: (o as? QuickCommand.ForceStop)?.app ?: continue
                Hearing.misfit(said, app)?.let { return Wish.Which(it, app, o) }
            }
            val own = plainWay(said) ?: return wish
            return wish.copy(orders = wish.orders.map { if (it is QuickCommand.Scroll && it.motion.direction == own.opposite()) QuickCommand.Scroll(it.motion.copy(direction = own)) else it })
        }
        return wish
    }

    private val OPENING = Regex("^(?:jarvis,? )?(?:paki-?)?(?:buksan|open|i-?open|pumunta|punta|go)(?: mo)?(?: nga| po)?(?: ang| the| sa| to)?\\s+", RegexOption.IGNORE_CASE)
    private fun named(said: String, url: String): Boolean {
        val owner = com.tuc6.core.web.Address.site(com.tuc6.core.web.Address.host(url)).substringBefore('.').replace("-", "")
        return owner in said.lowercase().replace(Regex("[^a-z0-9]"), "") || Hearing.misfit(said, owner) == null
    }

    /** The one way named in [said], when it is only one and not a no ("hindi pababa"). */
    private fun plainWay(said: String): Direction? {
        val t = " " + said.lowercase().replace(Regex("[^\\p{L}\\s'-]"), " ").replace(Regex("\\s+"), " ") + " "
        if (Regex(" (swipe|i-swipe|hindi|huwag|wag|not|don't) ").containsMatchIn(t)) return null
        val up = Regex(" (pataas|paitaas|pa-taas|up|umakyat) ").containsMatchIn(t)
        val down = Regex(" (pababa|paibaba|pa-baba|down|bumaba) ").containsMatchIn(t)
        return if (up == down) null else if (up) Direction.UP else Direction.DOWN
    }

    private const val MAX_ORDERS = 5
    private const val MAX_APPS = 70
    /** The most of what is said at once, in tokens: a long text may be pasted in to be worked on. */
    private const val LONGEST = 8_000

    private fun clip(s: String, n: Int) = s.replace(Regex("\\s+"), " ").trim().let { if (it.length <= n) it else it.take(n) + "…" }
}

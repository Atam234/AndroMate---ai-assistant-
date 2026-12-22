package com.tuc6.core.agent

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
    /** The last exchanges, oldest first: what the user said, what TUC answered. */
    val turns: List<Pair<String, String>> = emptyList(),
    /** An order that stopped on a question to the user, and that question. */
    val asked: String = "",
)

/**
 * Understands an order that the phone's own rules do not know, with one short question to a quick
 * model: no picture, no steps. "Ang dilim ng screen" becomes "brightness up"; "yung isa naman" is
 * understood from what was said before. What comes back is one of a few kinds of wishes, and the
 * orders among them are in TUC's own plain words, so the same rules and the same questions before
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
        data object Stop : Wish()
    }

    /** What the phone does by itself, as told to the model. Each line's examples are understood by [QuickCommand] (a test sees to it). */
    val CAN = listOf(
        "scroll up", "scroll down", "scroll left", "scroll right", "scroll up a little", "scroll down 3 times", "scroll up to the end", "scroll down to the end", "keep scrolling down", "scroll down until Bluetooth",
        "go back", "go home", "recent apps", "notifications", "quick settings", "screenshot", "lock phone",
        "open YouTube", "close YouTube", "close all apps", "clear cache",
        "turn on wifi", "turn off bluetooth", "turn on mobile data", "turn on airplane mode", "turn on do not disturb", "turn on auto-rotate", "turn on location", "turn on dark mode", "turn on battery saver", "turn on nfc", "turn on auto brightness", "turn on flashlight",
        "volume up", "volume down", "volume 40%", "mute", "unmute", "brightness up", "brightness down", "brightness 40%",
        "play", "pause", "next song", "previous song",
        "alarm 7:30 am", "timer 5 minutes", "what time is it", "what day is it", "battery", "read my notifications", "clear notifications", "take a photo",
        "call Ana", "text Ana: I am on my way", "whatsapp Ana: I am on my way", "play lofi music on youtube", "google weather in Manila", "navigate to SM North", "restart phone", "shutdown",
    )

    /** [mode]: what the words alone suggest. True when a moment of thought is worth it. */
    fun worthAsking(said: String, mode: Router.Mode, now: Now): Boolean {
        val words = said.lowercase().split(Regex("[\\s,.!?]+")).filter { it.isNotBlank() }
        if (words.firstOrNull() in GREETING && words.size <= 4 && Router.wants(said) != Router.Mode.DO) return false
        return when (mode) {
            Router.Mode.DO -> true
            Router.Mode.TEACH, Router.Mode.POINT -> false
            // A question is answered at once; "ang ingay naman" may want something done.
            Router.Mode.CHAT -> Router.wants(said) == Router.Mode.DO && words.size <= 40 || words.isNotEmpty() && !said.trim().endsWith("?") && words.first() !in QUESTIONS && words.size <= (if (now.doing.isBlank()) 9 else 16) && words.any { it !in SMALL_TALK }
        }
    }
    private val QUESTIONS = setOf("ano", "anong", "sino", "sinong", "kailan", "bakit", "paano", "pano", "magkano", "ilan", "ilang", "alin", "what", "whats", "what's", "who", "when", "why", "how", "which", "is", "are", "does", "do", "did", "tell", "explain", "ipaliwanag", "write", "isulat", "gumawa", "translate")
    private val GREETING = setOf("hello", "hi", "kumusta", "kamusta", "musta", "salamat", "thanks", "thank", "good", "magandang", "maraming", "bye")
    private val SMALL_TALK = setOf("hello", "hi", "hey", "kumusta", "kamusta", "musta", "salamat", "thanks", "thank", "you", "ka", "po", "good", "morning", "evening", "afternoon", "magandang", "umaga", "hapon", "gabi", "araw", "ok", "okay", "galing", "ang", "mo", "nice", "wow", "haha", "jarvis", "maraming", "very", "much", "bye", "na", "sige")

    fun prompt(said: String, now: Now, apps: List<String>, whispered: Boolean = false): String = buildString {
        append("You are the understanding of TUC (called Jarvis), an assistant that runs the user's Android phone. Decide what the user wants now. You do not do it and you do not answer it: reply with ONE JSON object and nothing else.\n\n")
        append("{\"kind\":\"do\",\"orders\":[\"scroll up\"]}   the phone does this by itself. One or more of these orders, in English, in the order they should happen, written exactly like these: ")
        append(CAN.joinToString("; ")).append(". Keep names, messages and searches in the user's own words.\n")
        append("{\"kind\":\"work\",\"goal\":\"...\"}   something else to be done on the screen, step by step (tap, type, look for something inside an app). The goal says everything needed, also what is only understood from before, and nothing they did not ask for.\n")
        append("{\"kind\":\"show\",\"thing\":\"...\"}   they want to be shown where something is on the screen, not to have it tapped.\n")
        append("{\"kind\":\"see\"}   a question about what is on the screen now.\n")
        append("{\"kind\":\"read\",\"whole\":true}   read the screen aloud; whole: the entire page.\n")
        append("{\"kind\":\"talk\"}   conversation, or a question that has nothing to do with the screen.\n")
        append("{\"kind\":\"stop\"}   end what is being done now.\n")
        append("{\"kind\":\"ask\",\"say\":\"...\"}   only when it is truly unclear: one short question, in the user's language.\n\n")
        append("How to understand them:\n")
        append("- They speak Tagalog, Taglish or English. pataas, paitaas, taas, akyat = up; pababa, ibaba, baba = down; kaliwa = left; kanan = right; konti = a little; tuloy-tuloy = keep going; tigil, hinto, tama na, wag na = stop. \"Scroll up\" shows what is higher on the page.\n")
        append("- Their words were written down by ear").append(if (whispered) " from a whisper, where b sounds like p, d like t, g like k, v like f" else "").append(": when a word makes no sense, take the one that sounds like it and fits what is going on.\n")
        append("- A correction (\"hindi, pataas\", \"no, the other one\", \"mali\") changes the last order: give the corrected order in full. \"Ulit\", \"isa pa\", \"more\" repeat it.\n")
        append("- A complaint is a wish: \"ang dilim\" wants more brightness, \"ang ingay\" less volume, \"ang init ng phone\" the apps closed.\n")
        append("- Prefer do over work whenever its orders are enough. Opening an app and then doing something inside it is work.\n")
        append("- Never add anything they did not ask for. Being asked where something is, is never a wish to have it opened.\n\n")
        append("Now").append(if (now.doing.isBlank()) ": TUC is doing nothing." else ": TUC is ${now.doing}.").append('\n')
        if (now.asked.isNotBlank()) append("TUC is waiting for an answer to: ").append(clip(now.asked, 300)).append(". If this is that answer, give the whole order again with it filled in.\n")
        if (now.app.isNotBlank()) append("App in front: ").append(now.app).append('\n')
        if (apps.isNotEmpty()) append("Apps on this phone: ").append(apps.take(MAX_APPS).joinToString(", ") { it.replace(Regex("[\\n\\r,]+"), " ").take(28) }).append('\n')
        if (now.turns.isNotEmpty()) {
            append("Said before (oldest first):\n")
            for ((q, a) in now.turns.takeLast(4)) append("User: ").append(clip(q, 200)).append("\nTUC: ").append(clip(a, 200)).append('\n')
        }
        append("\nThe user says now: ").append(clip(said, 600))
    }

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
            "stop" -> Wish.Stop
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
            val own = plainWay(said) ?: return wish
            return wish.copy(orders = wish.orders.map { if (it is QuickCommand.Scroll && it.motion.direction == own.opposite()) QuickCommand.Scroll(it.motion.copy(direction = own)) else it })
        }
        return wish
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
    private fun clip(s: String, n: Int) = s.replace(Regex("\\s+"), " ").trim().let { if (it.length <= n) it else it.take(n) + "…" }
}

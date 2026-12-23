package com.tuc6.core

import com.tuc6.core.agent.Halt
import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Now
import com.tuc6.core.agent.Own
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Sound
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Buksan ang live" once came out as "Oo, bubuksan ko ang Loklok". Nothing may be opened that was not said. */
class WhichTest {
    private val apps = listOf(
        "Loklok", "Facebook", "Messenger", "YouTube", "GCash", "Play Store", "Gmail", "Google", "Chrome", "Shopee", "Lazada", "TikTok", "Spotify", "Instagram", "Settings", "Camera", "Clock",
        "Calculator", "Messages", "Phone", "Gallery", "Maps", "Claude", "ChatGPT", "Viber", "WhatsApp", "LINE", "Lite", "Netflix", "CapCut", "Shizuku", "Files", "Photos", "TUC6.0",
    )
    private val names = Hearing.Names(apps, listOf("Mama", "Jun"))
    private val liveOn = QuickCommand.Mine(Own.LIVE)
    private val liveOff = QuickCommand.Mine(Own.LIVE, on = false)
    private fun wrong(cases: List<String>, want: (String) -> Any?, got: (String) -> Any?) = cases.filter { got(it) != want(it) }.map { "$it -> ${got(it)}" }

    @Test fun liveIsPartOfTuc() {
        val on = listOf(
            "buksan ang live", "Buksan mo ang Live.", "pakibuksan ang live", "buksan mo na ang live", "open live", "open the live", "i-on ang live", "turn on live", "live", "Live mode", "mag-live", "mag live tayo",
            "mag-live na tayo", "start live", "simulan ang live", "go live", "buksan ang live mode", "buksan ang live ni Jarvis", "buksan nga ang live po", "Buksan ang gemini live", "buksan ang live voice", "buksan ang live ngayon",
        )
        assertEquals(emptyList(), wrong(on, { liveOn }, QuickCommand::parse))
        val off = listOf("patayin ang live", "isara ang live", "stop live", "itigil ang live", "itigil mo na ang live", "close live", "turn off live", "i-off ang live mode", "end live", "tapusin ang live", "stop the live")
        assertEquals(emptyList(), wrong(off, { liveOff }, QuickCommand::parse))
        // Ending Live is no stop and a new start.
        assertEquals(emptyList(), wrong(off, { null }, Halt::parse))
        assertTrue(off.none(Halt::meant))
        assertEquals(Halt(), Halt.parse("stop"))
        // Other kinds of live are not this.
        assertEquals(emptyList(), wrong(listOf("mag-live sa facebook", "buksan ang live sa tiktok", "open live wallpaper", "live score ng nba", "saan ang live", "huwag mong buksan ang live"), { true }) { QuickCommand.parse(it) !is QuickCommand.Mine })
    }

    @Test fun theOtherPartsToo() {
        val cases = mapOf(
            "buksan ang camera mo" to Own.CAMERA, "tuc camera" to Own.CAMERA, "camera mode" to Own.CAMERA, "open jarvis camera" to Own.CAMERA, "buksan ang camera ni jarvis" to Own.CAMERA,
            "buksan ang settings mo" to Own.SETTINGS, "open TUC settings" to Own.SETTINGS, "buksan ang settings ng tuc" to Own.SETTINGS, "bumalik sa chat ni jarvis" to Own.CHAT, "open tuc chat" to Own.CHAT,
        )
        assertEquals(emptyList(), cases.filter { QuickCommand.parse(it.key) != QuickCommand.Mine(it.value) }.map { "${it.key} -> ${QuickCommand.parse(it.key)}" })
        // The phone's own camera and settings stay what they were.
        assertEquals(QuickCommand.OpenApp("camera"), QuickCommand.parse("buksan ang camera"))
        assertEquals(QuickCommand.OpenApp("settings"), QuickCommand.parse("buksan ang settings"))
    }

    @Test fun liveHeardBadlyIsStillLive() {
        val heard = listOf(
            "buksan ang layb", "buksan ang laiv", "boksan ang layb", "open life", "buksan ang life", "buksan mo ang liv", "puksan ang layp", "buksan ang laib", "buksan ang the live", "buksan ang leave", "buksan ang life mode", "patayin ang layb",
        )
        for (how in Sound.How.entries) assertEquals(emptyList(), heard.map { it to QuickCommand.parse(Hearing.repair(it, names, how)) }.filter { it.second !is QuickCommand.Mine }.map { "$how $it" })
        // An app that really has that name keeps it, and being shown something is not about Live.
        assertEquals("buksan ang life", Hearing.repair("buksan ang life", Hearing.Names(apps + "Life")))
        assertEquals("ituro ang life", Hearing.repair("ituro ang life", names))
        // Loklok, said the way people say it, still opens Loklok.
        for (t in listOf("buksan ang loklok", "buksan ang lok lok", "open luklok", "buksan ang lock lock")) assertEquals("loklok", (QuickCommand.parse(Hearing.repair(t, names)) as QuickCommand.OpenApp).name.lowercase(), t)
    }

    @Test fun whatTheAiAnswersIsNotWhatWasSaid() {
        val replies = listOf(
            "Oo, bubuksan ko ang Loklok.", "oo bubuksan ko ang loklok", "Sige po, bubuksan ko na ang Loklok", "Opo, i-o-on ko ang flashlight", "Bubuksan ko na po ang YouTube.", "I'll open Loklok for you.", "Okay, opening Loklok.", "Sure! I will open it.", "Binubuksan ko na ang live",
        )
        assertTrue(replies.all(Hearing::isReply), replies.filterNot(Hearing::isReply).toString())
        val said = listOf("buksan ang live", "oo", "oo, buksan mo", "sige buksan mo na", "ano ang bubuksan ko", "hinahanap ko ang susi ko", "opening hours ng SM", "gusto kong buksan ang YouTube", "paano ko bubuksan ang live", "I am looking for my keys", "let me see", "ok jarvis i-scroll pataas", "okay lang ako")
        assertTrue(said.none(Hearing::isReply), said.filter(Hearing::isReply).toString())
    }

    private val sent = mutableListOf<String>()
    private fun brain(vararg replies: String): TucBrain {
        val left = ArrayDeque(replies.toList())
        return TucBrain(LlmClient(ProviderConfig(ProviderKind.GEMINI, "http://x", "k", "gemini-3.8-flash"), HttpTransport { url, _, body ->
            sent += body
            (if ("alt=sse" in url) "data: " else "") + """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(left.removeFirst())}}]}}]}"""
        }))
    }

    @Test fun aReplyInsteadOfTheWordsIsAskedForOnceMore() {
        val (heard, reply) = brain("Oo, bubuksan ko ang Loklok.", "buksan ang layb").replyTo(ByteArray(8), "", Now())
        assertEquals("buksan ang layb", heard)
        assertNull(reply)
        assertEquals(2, sent.size)
        // The apps on this phone are not told to who listens.
        assertTrue(sent.none { "Apps on this phone" in it })
        // Only the words, without the mark before them: good enough, when they are an order.
        assertEquals("i-on ang flashlight", brain("i-on ang flashlight").replyTo(ByteArray(8), "", Now()).first)
        assertEquals("buksan ang live", brain("Buksan ang Loklok?", "buksan ang live").replyTo(ByteArray(8), "", Now()).first)
        // The same when it puts its reply where the words belong; and when it does so again, nothing was heard.
        assertEquals("", brain("HEARD: Oo, bubuksan ko ang Loklok.\nOo, bubuksan ko.", "Sige, bubuksan ko ang Loklok").replyTo(ByteArray(8), "", Now()).first)
    }

    @Test fun anAppNobodyNamedIsNotOpened() {
        fun act(said: String, order: String) = Mind.read("""{"kind":"do","orders":["$order"]}""", said)
        val w = (act("buksan ang laik", "open Loklok") as Mind.Reply.Act).wish as Mind.Wish.Which
        assertEquals("laik" to "loklok", w.name to w.app)
        assertTrue(Hearing.options(w.name, w.app, names).let { "Live" in it && "Loklok" in it })
        assertEquals(emptyList(), Hearing.options("bombom", "Notion", names)) // not on this phone
        assertTrue((act("isara ang laik", "close Loklok") as Mind.Reply.Act).wish is Mind.Wish.Which)
        // Named, however it was spelled, or described: it is opened.
        for ((s, a) in listOf(
            "buksan ang pesbuk" to "Facebook", "buksan ang fb" to "Facebook", "buksan ang browser" to "Chrome", "buksan ang app na pang-edit ng video" to "CapCut", "buksan ang insta" to "Instagram", "open play store" to "Google Play Store",
            "buksan mo yung kanina" to "YouTube", "gusto kong manood ng pelikula" to "Netflix", "buksan ang lok lok" to "Loklok", "buksan ang gcash ko" to "GCash", "buksan ang mesenger" to "Messenger", "buksan ang tiktok lite" to "TikTok",
        )) assertTrue((act(s, "open $a") as Mind.Reply.Act).wish is Mind.Wish.Do, "$s $a")
        assertEquals(liveOn, ((act("pwede ba tayong mag-usap nang live", "start live") as Mind.Reply.Act).wish as Mind.Wish.Do).orders.single())
    }

    @Test fun itAsksWithNamesThatSoundLikeIt() {
        assertEquals("Live", Hearing.near("laym", Hearing.Names(apps - "LINE")).first())
        assertTrue("Live" in Hearing.near("laik", names), Hearing.near("laik", names).toString())
        assertTrue("Loklok" in Hearing.near("loklak", names))
        assertTrue(Hearing.near("laym", names).size in 1..3)
        // Not a badly heard app: something on the screen, or an ordinary word.
        val no = listOf("unang video", "send button", "pinto", "susi", "link sa baba", "facebook", "Live", "settings ng wifi", "browser", "bagong tab", "unang resulta", "profile ko", "comments")
        // An app that is simply not here is not "Location" either.
        val absent = listOf("Notion", "Waze", "Grab", "Canva", "Telegram", "Discord", "Pinterest", "Reddit", "Duolingo", "Zoom", "Twitter", "Steam", "Roblox", "Mobile Legends", "Maya", "Foodpanda", "Kumu", "bombom")
        assertEquals(emptyList(), absent.map { it to Hearing.near(it, names) }.filter { it.second.isNotEmpty() })
        assertEquals(emptyList(), no.map { it to Hearing.near(it, names) }.filter { it.second.isNotEmpty() })
    }

    @Test fun theAnswerIsFoundAmongTheNamesAsked() {
        val o = listOf("Live", "LINE", "Loklok")
        val cases = mapOf(
            "Live" to "Live", "yung live po" to "Live", "layb" to "Live", "buksan ang live" to "Live", "yung una" to "Live", "first one" to "Live", "loklok" to "Loklok", "lok lok" to "Loklok", "pangatlo" to "Loklok", "second" to "LINE", "line" to "LINE",
            "hindi" to null, "anong oras na" to null, "i-scroll pataas" to null, "buksan ang YouTube" to null, "kumusta ka na" to null,
        )
        assertEquals(emptyList(), cases.filter { Hearing.pick(it.key, o) != it.value }.map { "${it.key} -> ${Hearing.pick(it.key, o)}" })
        assertEquals("Live", Hearing.pick("oo", listOf("Live")))
        assertNull(Hearing.pick("oo", o))
    }

    @Test fun whatWasPickedIsRemembered() {
        val taught = Hearing.Names(apps, learned = mapOf("laik" to "Live", "ay ji" to "Instagram", "claude" to "ChatGPT", "gone" to "Not Here"))
        assertEquals(liveOn, QuickCommand.parse(Hearing.repair("buksan ang laik", taught)))
        assertEquals("buksan ang Instagram", Hearing.repair("buksan ang ay ji", taught))
        assertEquals("buksan ang claude", Hearing.repair("buksan ang claude", taught)) // an app's own name stays its own
        assertEquals("buksan ang gone", Hearing.repair("buksan ang gone", taught))
    }

    @Test fun twoWaysOfHearingItThatDisagreeAreAskedAbout() {
        assertEquals(listOf("Live", "Loklok"), Hearing.torn("buksan ang layb", "buksan ang Loklok", names))
        assertTrue("Loklok" in Hearing.torn("buksan ang loy", "buksan ang Loklok", names))
        for ((a, b) in listOf("buksan ang pesbuk" to "buksan ang Facebook", "chapter book scent" to "buksan ang Facebook", "buksan ang lak lak" to "buksan ang Loklok", "buksan ang ano" to "buksan ang Loklok", "ituro ang loy" to "ituro ang Loklok"))
            assertEquals(emptyList(), Hearing.torn(a, b, names), "$a / $b")
    }

    @Test fun theSpeechModelIsNotToldTheApps() {
        val v = Hearing.vocabulary()
        assertTrue("Live" in v && "buksan" in v && v.none { it in listOf("Loklok", "Facebook") })
        assertEquals(listOf("Live", "Loklok"), Hearing.vocabulary(listOf("Live", "Loklok")).take(2))
    }
}

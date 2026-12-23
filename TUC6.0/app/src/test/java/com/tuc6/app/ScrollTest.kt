package com.tuc6.app

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.overlay.AgentBar
import com.tuc6.app.overlay.MarkView
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** A long list in a stand-in app: it goes the way it was told, and a stop is a stop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScrollTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private lateinit var service: TucAccessibilityService
    private lateinit var engine: ShadowTextToSpeech

    private lateinit var list: MovingList
    private val turns get() = list.turns
    /** What the AI answers, by what it was asked; everything it was asked. */
    @Volatile private var ai: (String) -> String? = { null }
    private val asked = CopyOnWriteArrayList<String>()

    @Before fun start() {
        ShadowTextToSpeech.reset()
        ctx.tuc.settings.language = "English"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                asked += body
                val text = ai(body) ?: return MockResponse().setResponseCode(500)
                val json = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}}]}"""
                return if ("stream" in request.path!!) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $json\r\n\r\n") else MockResponse().setBody(json)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        service = Robolectric.buildService(TucAccessibilityService::class.java).create().get()
        list = MovingList(service).also { it.show() }
        TucAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        val voice = field<Any>("voice")
        engine = shadowOf(voice.javaClass.getDeclaredField("tts").apply { isAccessible = true }.get(voice) as TextToSpeech)
        engine.onInitListener.onInit(TextToSpeech.SUCCESS)
        pass(100)
    }

    @After fun stop() { service.onDestroy(); ctx.tuc.chat.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; ShadowTextToSpeech.reset() }

    private fun brain() { ctx.tuc.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash") }

    private fun <T> field(name: String): T { @Suppress("UNCHECKED_CAST") return TucAccessibilityService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service) as T }
    private val replies get() = ctx.tuc.chat.messages.filter { it.who == ChatLog.Who.TUC }.map { it.text }
    private fun waitFor(what: String, limit: Long = 12_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + limit
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; top ${list.top}, turns $turns, chat: ${ctx.tuc.chat.messages.map { it.text }}" }; Thread.sleep(10); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
    }
    private fun pass(ms: Long) { repeat((ms / 100).toInt()) { Thread.sleep(8); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS) } }
    /** Says it and waits until nothing is going on. */
    private fun say(t: String) { val n = replies.size; service.fromApp(t); waitFor("an answer to $t") { replies.size > n && ctx.tuc.scroller.motion == null && ctx.tuc.chat.state == ChatLog.State.IDLE } }

    @Test fun upIsUpAndDownIsDown() {
        for (t in listOf("i-scroll pataas", "scroll up", "scroll mo pataas", "paki scroll pataas po")) {
            list.from(20); say(t)
            assertEquals(t, listOf(20 - MovingList.PAGE), turns.toList())
        }
        for (t in listOf("i-scroll pababa", "scroll down")) {
            list.from(20); say(t)
            assertEquals(t, listOf(20 + MovingList.PAGE), turns.toList())
        }
        assertEquals(0, asked.size) // no AI in between
    }

    @Test fun anAppThatOnlyKnowsForwardAndBackwardGoesTheRightWayToo() {
        list.old = true; list.show()
        say("i-scroll pataas")
        assertEquals(listOf(20 - MovingList.PAGE), turns.toList())
    }

    @Test fun atTheTopItSaysSoAndDoesNotPretend() {
        list.from(0)
        say("i-scroll pataas")
        assertEquals(emptyList<Int>(), turns.toList())
        assertTrue(replies.last(), "already the top" in replies.last())
    }

    @Test fun stopReallyStops() {
        for (stop in listOf("stop", "tigil na", "stop mo na po", "tama na yan", "itigil mo na ang pag scroll", "wag ka na mag scroll")) {
            list.from(0); ctx.tuc.chat.clear()
            service.fromApp("tuloy-tuloy na scroll pababa")
            waitFor("it to go on by itself") { turns.size >= 2 }
            service.fromApp(stop)
            waitFor("the word that it stopped, after \"$stop\"") { replies.lastOrNull()?.startsWith("Stopped") == true }
            val n = turns.size
            pass(12_000)
            assertEquals("still scrolling after \"$stop\"", n, turns.size)
        }
    }

    @Test fun stopWorksWithoutTheName() {
        val ear = field<com.tuc6.app.wake.WakeEar>("ear")
        val calls = com.tuc6.app.wake.WakeEar::class.java.getDeclaredField("callbacks").apply { isAccessible = true }.get(ear) as com.tuc6.app.wake.WakeEar.Callbacks
        assertFalse(calls.stoppable()) // nothing runs: the word means nothing
        list.from(0)
        service.fromApp("tuloy-tuloy na scroll pababa")
        waitFor("it to go on by itself") { turns.size >= 2 }
        assertTrue(calls.stoppable())
        calls.onStop()
        waitFor("the end") { replies.lastOrNull()?.startsWith("Stopped") == true }
        assertFalse(calls.stoppable())
    }

    @Test fun whatWasLearnedIsKeptForThatNameOnly() {
        val s = ctx.tuc.settings
        s.learned = com.tuc6.app.wake.Learned("Jarvis", listOf("▁JA B I E CE", "▁JU D GE ▁BE ES"), emptyList())
        assertEquals(listOf("▁JA B I E CE", "▁JU D GE ▁BE ES"), s.learned!!.spoken)
        s.wakeName = "Friday"
        assertEquals(null, s.learned)
        s.wakeName = "Jarvis"; s.learned = null
    }

    @Test fun upWhileItGoesDownTurnsItRound() {
        list.from(0)
        service.fromApp("tuloy-tuloy na scroll pababa")
        waitFor("some pages") { turns.size >= 3 }
        val at = list.top; turns.clear()
        service.fromApp("pataas")
        waitFor("going up") { turns.size >= 2 }
        assertTrue("$turns from $at", turns.last() < at)
        service.fromApp("stop"); waitFor("the end") { ctx.tuc.scroller.motion == null }
    }

    @Test fun itScrollsUntilTheThingShowsAndPointsAtIt() {
        list.names = { if (it == 47) "Bluetooth" else "Row number $it" }
        list.from(0)
        say("scroll pababa hanggang makita mo ang Bluetooth")
        assertTrue("$turns", list.top in 47 - MovingList.SHOWN + 1..47)
        assertEquals("Bluetooth", field<MarkView>("marks").current.single().label)
    }

    @Test fun aComplaintIsUnderstoodWithWhatIsGoingOn() {
        brain()
        ai = { if ("pampaganda" in it) """{"kind":"do","orders":["scroll up"]}""" else null }
        say("ibalik mo sa taas ang pampaganda")
        assertEquals(listOf(20 - MovingList.PAGE), turns.toList())
        assertTrue(asked.any { "com.shop" in it })
    }

    /** The agent that never has enough of scrolling, as it happened to the user. */
    @Test fun stopEndsTheAgentToo() {
        brain()
        ai = { if ("You are Jarvis" in it) """{"kind":"work","goal":"find the red shoes in this list"}""" else """{"action":"scroll","direction":"down","say":"Looking further down"}""" }
        list.from(0)
        service.fromApp("hanapin mo sa listahan ang pulang sapatos at pindutin mo")
        waitFor("the agent at work") { turns.size >= 2 }
        service.fromApp("stop ka na")
        waitFor("the word that it stopped") { replies.any { it.startsWith("Stopped") } }
        val n = turns.size
        pass(6000)
        assertEquals(n, turns.size)
        assertFalse(replies.any { it.startsWith("⟳") }) // nothing claims to be at work
    }

    @Test fun theAgentDoesNotScrollForEver() {
        brain()
        ai = { if ("You are Jarvis" in it) """{"kind":"work","goal":"find the red shoes in this list"}""" else """{"action":"scroll","direction":"down","say":"Looking further down"}""" }
        list.from(0)
        service.fromApp("hanapin mo sa listahan ang pulang sapatos at pindutin mo")
        waitFor("giving up", 40_000) { replies.any { "did not find it" in it } }
        assertTrue("${turns.size}", turns.size <= 13)
    }

    @Test fun aNewOrderReplacesTheRunningOne() {
        list.from(0)
        service.fromApp("scroll pababa tuloy-tuloy")
        waitFor("some pages") { turns.size >= 2 }
        service.fromApp("i-scroll pataas ng isa")
        waitFor("the one page up") { replies.any { "Scrolled up" in it } }
        val n = turns.size
        assertTrue("$turns", turns[n - 1] == turns[n - 2] - MovingList.PAGE)
        pass(6000)
        assertEquals(n, turns.size)
    }

    @Test fun yesAndNoCanBeSaid() {
        service.fromApp("shutdown")
        waitFor("the question") { field<AgentBar>("agentBar").asking || ctx.tuc.chat.messages.any { it.question != null } }
        service.fromApp("hindi")
        waitFor("the answer") { replies.last() == "OK, I did not do it." || replies.last().contains("did not") }
        assertFalse(field<AgentBar>("agentBar").asking)
    }
}

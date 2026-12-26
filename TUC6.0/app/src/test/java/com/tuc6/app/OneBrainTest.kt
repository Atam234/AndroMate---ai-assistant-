package com.tuc6.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.core.agent.Mind
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.web.Fetch
import com.tuc6.core.web.UrlFetch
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** What the user's screenshots of 7.3 showed: research that was only talked about, answers in English, a name nobody listened for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class OneBrainTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var ai: (String) -> List<String>? = { listOf("Opo.") }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().substringBefore('?').endsWith("/models")) return MockResponse().setResponseCode(500)
                val body = request.body.readUtf8()
                asked += body
                val pieces = (ai(body) ?: return MockResponse().setResponseCode(500)).map { """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(it)}}]}}]}""" }
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(pieces.joinToString("") { "data: $it\r\n\r\n" })
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        app.chat.clear()
    }

    @After fun stop() { app.chat.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; app.web = UrlFetch() }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${app.chat.messages.map { it.text }}" }; Thread.sleep(15); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
    }
    private val replies get() = app.chat.messages.filter { it.who == ChatLog.Who.TUC }
    private fun answered() = app.chat.state == ChatLog.State.IDLE && replies.isNotEmpty() && replies.none { it.text.startsWith("⟳") }
    private val news = Fetch { url -> assertTrue(url, "news.google.com/rss/search?q=AI" in url); """<rss><channel><item><title>Bagong AI sa Maynila - Rappler</title><link>https://x.test/1</link><source url="https://rappler.com">Rappler</source></item></channel></rss>""" }

    @Test fun theNewsIsLookedUpAndTold() {
        app.web = news
        ai = { listOf("Ito ang balita sa AI.\n", "- May bagong AI sa Maynila (Rappler).") }
        app.jarvis.send("Mag research ka nga sa google ng mga balitang AI")
        waitFor("the news") { answered() && replies.last().link.isNotBlank() }
        assertEquals("Ito ang balita sa AI.\n- May bagong AI sa Maynila (Rappler).", replies.single().text)
        assertEquals("https://www.google.com/search?q=AI&tbm=nws", replies.single().link)
        assertTrue(asked.single(), "Bagong AI sa Maynila" in asked.single() && "Tagalog" in asked.single())
    }

    @Test fun aPromiseOfTheAiIsKept() {
        app.web = Fetch { "<rss><channel><item><title>iPhone 18 price - GMA</title><source>GMA</source></item></channel></rss>" }
        ai = { if ("Looked up:" in it) listOf("Nasa 60 libo.") else listOf("{\"kind\":\"look_up\",", "\"query\":\"iPhone 18 price Philippines\"}") }
        app.jarvis.send("magkano na ang iPhone 18")
        waitFor("the price") { answered() && replies.last().link.isNotBlank() }
        assertEquals(listOf("Nasa 60 libo."), replies.map { it.text }) // nothing of the JSON was shown
        assertEquals(2, asked.size)
    }

    @Test fun withoutTheWebItSaysSo() {
        app.web = Fetch { throw java.io.IOException("offline") }
        app.jarvis.send("ano ang balita ngayon")
        waitFor("the bad news") { answered() }
        assertTrue(replies.last().text, replies.last().text.startsWith("Wala akong nahanap tungkol diyan ngayon."))
        assertTrue(asked.isEmpty() && replies.last().link.startsWith("https://www.google.com/search"))
        // The web is there, the AI is not: the headlines themselves.
        app.web = news; ai = { null }
        app.jarvis.send("mag-research ka ng balita sa AI")
        waitFor("the headlines") { answered() && replies.size == 2 }
        assertTrue(replies.last().text, replies.last().text.startsWith("Ito ang nahanap ko:\n- Bagong AI sa Maynila (Rappler)"))
    }

    @Test fun kumustaIsAnsweredInTagalogWithOneQuestion() {
        ai = { listOf("Mabuti naman ", "po ako!") }
        app.jarvis.send("kumusta?")
        waitFor("the answer") { answered() }
        assertEquals("Mabuti naman po ako!", replies.single().text)
        assertTrue(asked.single(), "natural everyday Tagalog" in asked.single())
        app.jarvis.send("how are you today, my friend?")
        waitFor("the second answer") { answered() && replies.size == 2 }
        assertTrue("natural everyday Tagalog" !in asked.last() && "in English" in asked.last())
        // His own words follow too.
        assertEquals("Stopped.", app.phrase("Stopped."))
        app.heard("buksan mo ang ilaw"); assertEquals("Tumigil na.", app.phrase("Stopped."))
        app.heard("YouTube"); assertTrue(app.tagalog)
    }

    @Test fun whatWasThoughtWhileListeningIsNotAskedAgain() {
        app.jarvis.foresee("ano ang ulam natin", com.tuc6.core.agent.Coming().apply { end(Result.success(Mind.Reply.Say("Adobo po."))) })
        app.jarvis.send("ano ang ulam natin", spoken = true)
        waitFor("the answer") { answered() }
        assertEquals("Adobo po.", replies.single().text)
        assertTrue(asked.isEmpty())
    }

    @Test fun stopWhileHeThinksEndsItAtOnce() {
        val gate = java.util.concurrent.CountDownLatch(1)
        ai = { gate.await(8, TimeUnit.SECONDS); listOf("Huli na ito.") }
        app.jarvis.send("ikuwento mo ang buhay ni Rizal")
        waitFor("the question at the AI") { asked.isNotEmpty() }
        assertTrue(replies.single().text.startsWith("⟳"))
        app.jarvis.send("stop")
        waitFor("the stop") { replies.none { it.text.startsWith("⟳") } }
        gate.countDown() // the answer that comes anyway is not shown
        repeat(30) { Thread.sleep(15); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
        assertEquals(listOf("Itinigil ko na."), replies.map { it.text })
    }

    @Test fun troubleWithTheAiIsToldInTagalog() {
        ai = { null }
        app.jarvis.send("kumusta ka na ba?")
        waitFor("the trouble") { answered() }
        assertTrue(replies.single().text, "server ng AI" in replies.single().text)
    }

    private fun texts(v: View): List<String> = if (!v.isShown) emptyList() else (listOfNotNull((v as? TextView)?.text?.toString()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { texts(g.getChildAt(it)) } } ?: emptyList()))

    @Test fun nobodyCallsInVain() {
        assertTrue(app.settings.wakeOn) // he listens for his name unless told not to
        val act = Robolectric.buildActivity(ChatActivity::class.java).setup()
        val root = act.get().window.decorView
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue("${texts(root)}", texts(root).any { "the microphone is not allowed yet" in it })
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        app.settings.wakeOn = false
        ShadowLooper.idleMainLooper(1600, TimeUnit.MILLISECONDS)
        assertTrue("${texts(root)}", texts(root).any { "does not hear you call" in it })
        root.findButton("Let him hear me").performClick()
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue(app.settings.wakeOn)
        assertFalse("${texts(root)}", texts(root).any { "does not hear you call" in it || "not allowed" in it })
        // "LISTENING" goes away when nobody listens any more.
        app.chat.setStatus("TUC ▸ LISTENING ▸ WHISPER"); app.chat.state = ChatLog.State.LISTENING; app.chat.state = ChatLog.State.IDLE
        assertEquals("", app.chat.status)
        act.pause().stop().destroy()
    }

    private fun View.findButton(label: String): View = find(label) ?: error("no \"$label\"")
    private fun View.find(label: String): View? = if ((this as? TextView)?.text?.toString().equals(label, true)) this else (this as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { g.getChildAt(it).find(label) } }
}

package com.tuc6.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.chat.PictureView
import com.tuc6.app.overlay.AgentBar
import com.tuc6.app.overlay.MarkView
import com.tuc6.app.util.Images
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.web.Fetch
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.UrlFetch
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** "Turuan mo ako gumawa ng GitHub account": the answer from the web with its pictures, and being led through it on the website. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class TeachingTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var ai: (String) -> String? = { "Opo." }
    private var service: TucAccessibilityService? = null

    private val help = """<html><head><title>Creating an account on GitHub - GitHub Docs</title></head><body><main><h1>Creating an account</h1>
        <p>Create a personal account to get started with GitHub. You need an email address that you can open on this phone, since a code is sent to it.</p>
        <ol><li>Navigate to https://github.com/.</li><li>Click <b>Sign up</b>.<img src="/signup.png" width="900" height="500"></li><li>Follow the prompts.</li></ol></main></body></html>"""
    private val found = """<div class="result"><a class="result__a" href="https://docs.github.com/en/account">Creating an account</a><a class="result__snippet">Create a personal account.</a></div>
        <div class="result"><a class="result__a" href="https://github.com/signup">Join GitHub</a></div>"""
    private val fetched = CopyOnWriteArrayList<String>()
    private val web = object : Fetch {
        override fun get(url: String): String { fetched += url; return when { "html.duckduckgo" in url -> found; url == "https://docs.github.com/en/account" -> help; else -> throw java.io.IOException("away") } }
        override fun bytes(url: String): ByteArray { fetched += url; if (!url.endsWith("signup.png")) throw java.io.IOException("away")
            return Images.jpeg(Bitmap.createBitmap(900, 500, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(Color.rgb(40, 120, 220)) }) }
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().substringBefore('?').endsWith("/models")) return MockResponse().setResponseCode(500)
                val body = request.body.readUtf8()
                asked += body
                val words = ai(body) ?: return MockResponse().setResponseCode(500)
                val reply = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":${org.json.JSONObject.quote(words)}}]}}]}"
                return if ("stream" in request.path.orEmpty()) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $reply\r\n\r\n") else MockResponse().setHeader("Content-Type", "application/json").setBody(reply)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        app.web = web
        app.chat.clear()
    }

    @After fun stop() { service?.onDestroy(); app.chat.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; app.web = UrlFetch(); ShadowTextToSpeech.reset() }

    private fun waitFor(what: String, limit: Long = 15_000, step: Long = 50, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + limit
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${app.chat.messages.map { it.text }}; asked ${asked.size}" }; Thread.sleep(10); ShadowLooper.idleMainLooper(step, TimeUnit.MILLISECONDS) }
    }
    private fun pass(ms: Long) { repeat((ms / 100).toInt()) { Thread.sleep(4); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS) } }
    private val replies get() = app.chat.messages.filter { it.who == ChatLog.Who.TUC }

    private val answer = "Madali lang po ito, mga limang minuto.\n1. Buksan ang github.com [1].\n2. Pindutin ang **Sign up** sa itaas [1].\n[[pic 1]]\n3. Sundan ang mga tanong.\n[[open https://github.com/signup]]"
    private fun teacher(body: String): String? = when {
        "Found on the web" in body || "[1] " in body -> answer
        else -> """{"query":"how to create a GitHub account","site":"github.com"}"""
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    @Test fun howToWithPicturesSourcesAndAButton() {
        ai = ::teacher
        val a = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
        app.jarvis.send("turuan mo ako gumawa ng GitHub account")
        waitFor("the answer", step = 12) { app.chat.state == ChatLog.State.IDLE && replies.isNotEmpty() && !replies.last().text.startsWith("⟳") }
        val m = replies.single()
        assertTrue(m.text, "[[pic 1]]" in m.text && "[[open" !in m.text)
        assertEquals(listOf("https://docs.github.com/signup.png"), m.extras.pics.map { it.url })
        assertEquals("https://github.com/signup", m.extras.plan?.url)
        assertTrue(m.extras.plan!!.steps, "Sign up" in m.extras.plan!!.steps)
        assertTrue(fetched.toString(), fetched.any { "how+to+create+a+GitHub+account" in it || "how%20to%20create" in it })
        assertTrue("the AI saw the pictures", asked.any { "[1] " in it && ("inline_data" in it || "inlineData" in it) })
        assertTrue("[[" !in m.plain && "[1]" !in m.plain)
        waitFor("the pictures") { !app.jarvis.illustrates }
        assertEquals("a picture was asked for with every step", 3, m.extras.cards.size)
        // On the page: the words around the picture, where it is from, and the way there.
        waitFor("the picture on the page") { views(a.window.decorView).any { it is PictureView && it.isShown } }
        val texts = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("$texts", texts.any { it.startsWith("Madali lang") && "[[" !in it } && texts.any { it.startsWith("2. Pindutin ang Sign up") } && texts.any { it.startsWith("3. Sundan") })
        assertTrue("$texts", texts.any { it.equals("1 docs.github.com", true) } && texts.any { it.equals("Guide me on github.com", true) })
        // It is all there after a restart too.
        waitFor("saving") { java.io.File(ctx.filesDir, "chats/${ctx.tuc.chat.chat.id}.json").let { it.isFile && "signup.png" in it.readText() } }
        val again = ChatLog(ctx).messages.last()
        assertEquals(m.extras, again.extras)
        a.finish()
    }

    @Test fun withoutTheWebAHowToIsStillAnswered() {
        app.web = Fetch { throw java.io.IOException("offline") }
        ai = { if ("\"site\"" in it) null else "Pindutin ang **Bago**." }
        app.jarvis.send("turuan mo ako gumawa ng email sa Gmail")
        waitFor("the answer", step = 12) { app.chat.state == ChatLog.State.IDLE && replies.isNotEmpty() && !replies.last().text.startsWith("⟳") }
        assertTrue(replies.last().text, replies.last().text.startsWith("Pindutin ang **Bago**."))
        assertTrue(replies.last().extras.pics.isEmpty())
    }

    @Test fun whenNothingFitsGeminiAnswersFromMemoryButNeverMakesUpNews() {
        app.web = Fetch { u -> if ("bing.com/search" in u) "<rss><channel><item><title>Create - Minecraft Mods</title><link>https://a.org/create</link></item></channel></rss>" else throw java.io.IOException("away") }
        ai = { if ("Nothing that fits was found" in it) "Mount Apo po, mula sa alaala ko." else "no" }
        app.jarvis.lookUp("ano ang pinakamataas na bundok sa Pilipinas", LookUp("tallest mountain in the Philippines"), spoken = false)
        waitFor("the answer", step = 12) { app.chat.state == ChatLog.State.IDLE && replies.isNotEmpty() && !replies.last().text.startsWith("⟳") }
        assertTrue(replies.last().text, replies.last().text.startsWith("Mount Apo"))
        assertTrue("the mod is no source: ${replies.last().extras.sources}", replies.last().extras.sources.isEmpty())
        val before = asked.size
        for (l in listOf(LookUp("AI", news = true), LookUp("Mayon Volcano", pictures = true))) {
            val n = replies.size
            app.jarvis.lookUp("x", l, spoken = false)
            waitFor("no answer", step = 12) { app.chat.state == ChatLog.State.IDLE && replies.size > n && !replies.last().text.startsWith("⟳") }
            assertTrue(replies.last().text, replies.last().text.startsWith("Wala akong nahanap"))
            assertNotNull(replies.last().link)
        }
        assertEquals("not asked to make something up", before, asked.size)
    }

    // ---- on the website itself --------------------------------------------------------------------------

    private fun page(address: String, vararg texts: Pair<String, Int>, pkg: String = "com.android.chrome") {
        val all = Rect(0, 0, 1233, 2673)
        fun node(t: String, y: Int, kind: String) = AccessibilityNodeInfo.obtain().apply {
            text = t; className = kind; packageName = pkg; isVisibleToUser = true; isEnabled = true; isEditable = kind.endsWith("EditText"); setBoundsInScreen(Rect(60, y, 1100, y + 90))
        }
        val root = AccessibilityNodeInfo.obtain().apply { className = "android.widget.FrameLayout"; packageName = pkg; isVisibleToUser = true; setBoundsInScreen(all) }
        if (address.isNotBlank()) shadowOf(root).addChild(node(address, 110, "android.widget.EditText"))
        for ((t, y) in texts.toList() + (1..6).map { "Footer link ${"abcdef"[it - 1]}" to 1700 + it * 100 }) shadowOf(root).addChild(node(t, y, "android.widget.Button"))
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).apply { setType(AccessibilityWindowInfo.TYPE_APPLICATION); setRoot(root); setActive(true); setBoundsInScreen(all) }
        shadowOf(service).setWindows(listOf(w))
    }

    private fun event(type: Int, pkg: String = "com.android.chrome") = service!!.onAccessibilityEvent(AccessibilityEvent.obtain(type).apply { packageName = pkg })
    private fun field(name: String): Any? = TucAccessibilityService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)
    private val marks get() = field("marks") as MarkView
    private val strip get() = views((field("agentBar") as AgentBar).view).filterIsInstance<TextView>().map { it.text.toString() }
    private val looks get() = asked.count { "one next thing" in it }

    private fun turnOn() {
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        service = Robolectric.buildService(TucAccessibilityService::class.java).create().get()
        page("", "Home" to 400, "Files" to 700, "Clock" to 900, pkg = "com.launcher")
        TucAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        val voice = field("voice")!!
        shadowOf(voice.javaClass.getDeclaredField("tts").apply { isAccessible = true }.get(voice) as TextToSpeech).onInitListener.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
    }

    @Test fun ledThroughItOnTheWebsite() {
        turnOn()
        ai = { b ->
            when {
                "one next thing" !in b -> teacher(b)
                "Welcome to your dashboard" in b -> "May account na po kayo. [[done]]"
                "Continue" in b -> "I-type ang email ninyo rito. [ARROW:\"Email\"] [[then: \"Continue\"]]"
                else -> "Pindutin ang **Sign up** sa itaas. [ARROW:\"Sign up\"]"
            }
        }
        app.jarvis.send("turuan mo ako gumawa ng GitHub account")
        waitFor("the steps", step = 12) { replies.lastOrNull()?.extras?.plan != null }
        app.jarvis.guide(replies.last().extras.plan!!)
        waitFor("the browser") { shadowOf(ctx as Application).peekNextStartedActivity() != null || shadowOf(service).peekNextStartedActivity() != null }
        val i = generateSequence { shadowOf(service).nextStartedActivity ?: shadowOf(ctx as Application).nextStartedActivity }.first { it.action == Intent.ACTION_VIEW }
        assertEquals("https://github.com/signup", i.dataString)
        page("github.com", "Sign up" to 300, "Sign in" to 500, "Pricing" to 700, "About" to 900)
        waitFor("the arrow on Sign up") { marks.current.singleOrNull()?.label.orEmpty().let { marks.current.size == 1 } && strip.any { "Pindutin ang Sign up" in it } }
        assertEquals(1, looks)
        assertTrue("the steps go along", "Steps found on the web" in asked.last() && "Website open: github.com" in asked.last())
        // Nothing happens: nothing is asked, however long it takes.
        pass(20_000)
        assertEquals(1, looks); assertEquals(1, marks.current.size)
        // They tap it: another page comes, and he sees that by himself.
        event(AccessibilityEvent.TYPE_VIEW_CLICKED)
        page("github.com/signup", "Enter your email" to 300, "Email" to 500, "Continue" to 900)
        event(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        waitFor("the second step") { strip.any { "I-type ang email" in it } }
        assertEquals(2, looks)
        // They type; the button that comes after is pointed at without asking the AI again.
        event(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
        waitFor("the arrow on Continue") { strip.any { "Continue" in it } }
        assertEquals(2, looks)
        event(AccessibilityEvent.TYPE_VIEW_CLICKED)
        page("github.com/dashboard", "Welcome to your dashboard" to 300, "New repository" to 600)
        event(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        waitFor("the end") { replies.last().text.startsWith("✓") }
        assertEquals("✓ May account na po kayo.", replies.last().text)
        assertNull(field("guide")); assertTrue(marks.current.isEmpty())
    }

    @Test fun wordsOnTheWayAndStop() {
        turnOn()
        page("github.com", "Sign up" to 300, "Sign in" to 500, "Pricing" to 700, "About" to 900)
        ai = { b -> if ("They say now" in b) "Nasa itaas po, sa kanan. [ARROW:\"Sign up\"]" else "Pindutin ang **Sign up**. [ARROW:\"Sign up\"]" }
        service!!.fromApp("ano ang gagawin ko dito")
        waitFor("the first step") { strip.any { "Pindutin ang Sign up" in it } }
        service!!.fromApp("hindi ko makita")
        waitFor("a second look") { strip.any { "Nasa itaas po" in it } }
        assertTrue("hindi ko makita" in asked.last())
        // Pause: the arrow goes, nothing is asked; go on: it is back.
        service!!.fromApp("sandali lang")
        assertTrue(marks.current.isEmpty()); assertNotNull(field("guide"))
        val n = looks
        event(AccessibilityEvent.TYPE_VIEW_CLICKED); pass(6_000)
        assertEquals(n, looks)
        service!!.fromApp("stop")
        assertNull(field("guide")); assertTrue(marks.current.isEmpty())
        assertFalse((field("agentBar") as AgentBar).isShown)
        pass(6_000)
        assertEquals("nothing goes on after stop", n, looks)
    }
}

package com.tuc6.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.chat.LessonCard
import com.tuc6.app.chat.Lessons
import com.tuc6.app.util.Images
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.web.Card
import com.tuc6.core.web.Fetch
import com.tuc6.core.web.UrlFetch
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Taught with pictures: each step has one, with arrows on it and its own explanation; what the web does not have is drawn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PictureLessonTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val fetched = CopyOnWriteArrayList<String>()
    private var answer = ""
    private var aim: (String) -> String = { "[]" }
    private var draws = true

    private val web = object : Fetch {
        override fun get(url: String): String {
            fetched += url
            fun shot(n: Int, t: String) = """<a class="iusc" m="{&quot;murl&quot;:&quot;https://img.org/$n.jpg&quot;,&quot;turl&quot;:&quot;https://t.org/$n&quot;,&quot;purl&quot;:&quot;https://knots.org/$n&quot;,&quot;t&quot;:&quot;$t&quot;}"></a>"""
            return when {
                "bing.com/images" in url && "wide" in url -> shot(7, "Necktie wide end over narrow")
                "bing.com/images" in url -> (1..3).joinToString("") { shot(it, "How to tie a necktie $it") }
                "html.duckduckgo" in url -> """<div class="result"><a class="result__a" href="https://knots.org/tie">How to tie a necktie</a></div>"""
                url == "https://knots.org/tie" -> "<html><head><title>How to tie a necktie</title></head><body><main><p>${"Put the necktie around your neck. ".repeat(30)}</p></main></body></html>"
                else -> throw IOException("no")
            }
        }
        override fun bytes(url: String): ByteArray = Images.jpeg(Bitmap.createBitmap(500, 380, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(url.hashCode() and 255, 120, 200)) })
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().substringBefore('?').endsWith("/models")) return MockResponse().setResponseCode(500)
                val body = request.body.readUtf8(); asked += body
                val t = when {
                    "This sheet holds" in body -> aim(body)
                    "You draw teaching pictures" in body -> if (draws) Regex("=== (\\d+)\\\\nIt explains").findAll(body).joinToString("") { SampleLesson.drawing(it.groupValues[1].toInt()) } else return MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"no","status":"INVALID_ARGUMENT"}}""")
                    "Someone wants to learn this" in body -> """{"goal":"magtali ng necktie","query":"how to tie a necktie","screen":false}"""
                    "look this up on the web" in body -> """{"queries":["necktie"]}"""
                    else -> answer
                }
                val piece = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(t)}}]}}]}"""
                return if ("alt=sse" in request.path.orEmpty()) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $piece\r\n\r\n") else MockResponse().setBody(piece)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        app.web = web; app.chat.clear(); app.memories.clear(); Lessons.reader = { emptyList() }
    }

    @After fun stop() { app.chat.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; app.web = UrlFetch() }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${app.chat.messages.map { it.text to it.extras.cards }}" }; Thread.sleep(15); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
    }
    private fun View.all(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
    private fun View.texts() = all().filterIsInstance<TextView>()
    private fun finished() = app.chat.state == ChatLog.State.IDLE && app.chat.messages.lastOrNull()?.let { m -> m.who == ChatLog.Who.TUC && !m.text.startsWith("⟳") && m.extras.cards.isNotEmpty() && m.extras.cards.all { it.state == Card.State.DONE || it.state == Card.State.NONE } } == true

    private val steps = "Limang minuto lang po ito.\n1. **Isabit** ang necktie sa leeg. [1]\n[[pic 1 | wide end = Mas mahaba ito]]\n2. Itawid ang malapad na dulo.\n[[draw | Necktie wide end crossing over the narrow end | wide end = Itawid ito]]\n3. Higpitan ang buhol.\n4. Ayusin ang kuwelyo.\n[[draw | Folded collar | collar = Itupi pababa]]"

    @Test fun everyStepHasAPictureWithArrowsAndWords() {
        answer = steps
        // The first picture and the one that was looked for fit; the button is on the left half of picture 1.
        aim = { body ->
            assertTrue("inline_data" in body && "Picture 1 explains: 1. Isabit ang necktie sa leeg." in body)
            """[{"picture":1,"fits":true,"things":[{"thing":1,"box_2d":[300,50,600,250]}]},{"picture":2,"fits":true,"things":[{"thing":1,"box_2d":[300,600,600,800]}]}]"""
        }
        val screen = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
        app.jarvis.send("paano magtali ng necktie")
        waitFor("the words") { app.chat.state == ChatLog.State.IDLE && app.chat.messages.lastOrNull()?.text?.startsWith("Limang") == true }
        waitFor("the pictures") { finished() }
        val m = app.chat.messages.last(); val c = m.extras.cards
        assertEquals(4, c.size); assertTrue("$c", c.all { it.state == Card.State.DONE && it.there })
        assertTrue("found on the web, and pointed at", c[0].pic.svg.isEmpty() && c[0].spots.single().placed && c[0].spots.single().say == "Mas mahaba ito")
        assertEquals("a step the first search had nothing for got its own", "https://img.org/7.jpg", c[1].pic.url)
        assertTrue("steps nothing was found for are drawn, with arrows", listOf(c[2], c[3]).all { it.pic.svg.isNotEmpty() && it.spots.isNotEmpty() && it.spots.all { s -> s.placed } })
        assertEquals("by hand: nothing to be led through on a screen", null, m.extras.plan)
        assertTrue("no screenshots of a necktie", fetched.none { "screenshot" in it })
        ShadowLooper.idleMainLooper(1500, TimeUnit.MILLISECONDS)
        // In the chat: words, picture, words, picture …
        val page = screen.window.decorView
        val cards = page.all().filterIsInstance<LessonCard>()
        assertEquals(4, cards.size); assertTrue(cards.all { it.visibility == View.VISIBLE && it.contentDescription.startsWith("Picture: ") })
        assertTrue("${cards[0].contentDescription}", "Mas mahaba ito" in cards[0].contentDescription)
        assertTrue(page.texts().any { it.text.toString().startsWith("Drawn by Jarvis", ignoreCase = true) })
        // The lesson plays through them, each with its explanation.
        page.texts().first { it.text.toString().contains("Play lesson", ignoreCase = true) }.performClick()
        val dialog = ShadowDialog.getLatestDialog()
        fun shown() = dialog.window!!.decorView.texts().map { it.text.toString() }
        assertTrue("${shown()}", shown().any { "Isabit ang necktie" in it } && "1 / 4" in shown())
        waitFor("it goes on by itself") { "4 / 4" in shown() }
        waitFor("and ends") { shown().any { it.equals("Play", ignoreCase = true) } }
        assertTrue("${shown()}", shown().any { "Ayusin ang kuwelyo" in it })
        dialog.dismiss()
        // All of it is there after a restart.
        waitFor("saving") { java.io.File(ctx.filesDir, "chats/${ctx.tuc.chat.chat.id}.json").let { it.isFile && "drawn:" in it.readText() } }
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        assertEquals(m.extras, ChatLog(ctx).messages.last().extras)
        screen.finish()
    }

    @Test fun aPictureThatDoesNotShowItIsNotUsed() {
        answer = steps
        aim = { """[{"picture":1,"fits":false,"things":[]},{"picture":2,"fits":false,"things":[]}]""" }
        app.jarvis.send("turuan mo ako magtali ng necktie")
        waitFor("the pictures") { finished() }
        assertTrue(app.chat.messages.last().extras.cards.all { it.pic.svg.isNotEmpty() })
    }

    @Test fun whenNothingCanBeDrawnTheWordsStay() {
        answer = steps; draws = false
        app.jarvis.send("turuan mo ako magtali ng necktie")
        waitFor("the pictures") { finished() }
        val c = app.chat.messages.last().extras.cards
        // The AI gave no word on the first one: it stays, without an arrow.
        assertEquals(listOf(Card.State.DONE, Card.State.NONE, Card.State.NONE, Card.State.NONE), c.map { it.state })
        assertTrue("4. Ayusin" in app.chat.messages.last().text)
    }

    @Test fun stopIsStop() {
        answer = steps
        val go = java.util.concurrent.CountDownLatch(1)
        aim = { go.await(8, TimeUnit.SECONDS); "[]" }
        app.jarvis.send("turuan mo ako magtali ng necktie")
        waitFor("the pictures begin") { app.jarvis.illustrates && asked.any { "This sheet holds" in it } }
        assertEquals("getting the pictures ready", app.jarvis.doing())
        app.jarvis.send("stop")
        waitFor("it stops, before the AI has answered") { !app.jarvis.illustrates }
        val m = app.chat.messages.first { it.text.startsWith("Limang") }
        assertTrue("nothing waits any more", !app.jarvis.illustrates && m.extras.cards.isNotEmpty() && m.extras.cards.all { it.state == Card.State.DONE || it.state == Card.State.NONE })
        val was = m.extras; go.countDown()
        repeat(40) { Thread.sleep(20); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
        assertEquals("nothing comes after it", was, m.extras)
        assertTrue(asked.none { "You draw teaching pictures" in it })
    }

    @Test fun picturesToSeeAreEachExplained() {
        answer = "Ito po ang necktie.\n1. **Buhol.** Ganito ang Windsor.\n[[pic 2 | knot = Ang buhol]]\n2. **Tela.** Seda ito.\n[[pic 1 | cloth = Seda]]"
        aim = { """[{"picture":1,"fits":true,"things":[{"thing":1,"box_2d":[300,50,600,250]}]}]""" }
        app.jarvis.send("ipakita mo ang 2 larawan ng necktie")
        waitFor("the pictures") { finished() }
        val c = app.chat.messages.last().extras.cards
        assertEquals(2, c.size); assertTrue(c.all { it.state == Card.State.DONE && it.pic.svg.isEmpty() }); assertTrue(c[0].spots.single().placed && !c[1].spots.single().placed)
        assertTrue("nothing is drawn in place of a photo", asked.none { "You draw teaching pictures" in it })
    }

    @Test fun anAnswerInWordsCanBeHadWithPictures() {
        app.chat.add(ChatLog.Who.USER, "ano ang photosynthesis?")
        app.chat.add(ChatLog.Who.TUC, "Ito po ang paraan ng halaman para gumawa ng pagkain. ".repeat(5))
        val screen = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        answer = "Pagkain ng halaman.\n1. Araw.\n[[draw | sun over a leaf | sun = Liwanag]]"
        val b = assertNotNull(screen.window.decorView.texts().firstOrNull { it.text.toString().contains("Show with pictures", ignoreCase = true) }).let { screen.window.decorView.texts().first { it.text.toString().contains("Show with pictures", ignoreCase = true) } }
        b.performClick()
        waitFor("the pictures") { finished() }
        assertTrue(app.chat.messages.last().extras.cards.single().pic.svg.isNotEmpty())
        assertTrue(asked.any { "a teacher who explains with pictures" in it })
        screen.finish()
    }
}

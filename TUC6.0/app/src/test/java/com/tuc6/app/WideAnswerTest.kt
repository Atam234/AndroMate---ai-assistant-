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
import com.tuc6.app.util.Images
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** A question that deserves it is answered out of about twenty websites, with about fifteen pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WideAnswerTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val opened = CopyOnWriteArrayList<String>()
    private val all = (1..15).joinToString(", ")

    /** Thirty websites and thirty pictures about solar panels. */
    private val web = object : Fetch {
        override fun get(url: String): String {
            opened += url
            fun hits(from: Int) = (from until from + 10).joinToString("") { """<div class="result"><a class="result__a" href="https://site$it.example$it.org/solar">Solar panel guide $it</a></div>""" }
            return when {
                "html.duckduckgo" in url -> if ("&s=" in url) hits(11) else hits(1)
                "bing.com/images" in url -> (1..30).joinToString("") { """<a class="iusc" m="{&quot;murl&quot;:&quot;https://img.org/solar-$it.jpg&quot;,&quot;turl&quot;:&quot;https://t.org/$it&quot;,&quot;purl&quot;:&quot;https://site$it.org/p&quot;,&quot;t&quot;:&quot;Solar panel $it&quot;}"></a>""" }
                "/solar" in url && "example" in url -> "<html><head><title>Solar panel guide of ${url.substringAfter("//").substringBefore('/')}</title></head><body><main><p>${"A solar panel costs so much here. ".repeat(60)}</p></main></body></html>"
                else -> throw IOException("no")
            }
        }
        override fun bytes(url: String): ByteArray = Images.jpeg(Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(url.hashCode() and 255, 120, 200)) })
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().substringBefore('?').endsWith("/models")) return MockResponse().setResponseCode(500)
                asked += request.body.readUtf8()
                val t = "Mga P100,000 pataas po ang isang set [1, 7].\n- Mas mura kapag walang battery [20].\n[[pic $all]]"
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":${kotlinx.serialization.json.JsonPrimitive(t)}}]}}]}\r\n\r\n")
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        app.web = web; app.chat.clear(); app.memories.clear(); app.memories.keep("may bahay ako sa Cebu"); com.tuc6.app.chat.Lessons.reader = { emptyList() }
    }

    @After fun stop() { app.chat.clear(); app.memories.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; app.web = UrlFetch() }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${app.chat.messages.map { it.text }}" }; Thread.sleep(15); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
    }
    private fun View.all(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
    private fun View.texts() = all().filterIsInstance<TextView>()

    @Test fun twentyWebsitesAndFifteenPictures() {
        val screen = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
        app.jarvis.send("mag-research ka ng solar panel, 20 website at 15 picture")
        waitFor("an answer") { app.chat.state == ChatLog.State.IDLE && app.chat.messages.lastOrNull()?.let { it.who == ChatLog.Who.TUC && !it.text.startsWith("⟳") } == true }
        val m = app.chat.messages.last()
        assertEquals(20, m.extras.sources.map { it.host }.distinct().size); assertTrue("${m.extras.pics.size}", m.extras.pics.size >= 15)
        assertTrue("pages were read", opened.count { "example" in it } >= 15)
        val body = asked.single { "[20] " in it }
        assertTrue("inline" in body && "May bahay ako sa Cebu" in body)
        assertTrue("nothing of the memory goes to a website", opened.none { "Cebu" in it })
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        val page = screen.window.decorView
        // All fifteen are there, and each can be looked at, one after the other.
        val tiles = page.all().filter { it.contentDescription?.endsWith("Tap to enlarge.") == true }
        assertEquals(15, tiles.size)
        tiles[13].performClick()
        val dialog = ShadowDialog.getLatestDialog().window!!.decorView
        assertNotNull(dialog.texts().firstOrNull { it.text.toString() == "14 / 15" })
        dialog.texts().first { it.text.toString().equals("Next", ignoreCase = true) }.performClick()
        assertNotNull(dialog.texts().firstOrNull { it.text.toString() == "15 / 15" })
        assertTrue(dialog.texts().none { it.text.toString().equals("Next", ignoreCase = true) })
        // The websites are a tap away, and each opens.
        page.texts().first { it.text.toString().equals("20 websites", ignoreCase = true) }.performClick()
        val rows = page.all().filter { it.contentDescription?.startsWith("Open source ") == true }
        assertEquals(20, rows.size)
        rows[19].performClick()
        assertEquals(m.extras.sources[19].url, shadowOf(app).nextStartedActivity.dataString)
    }
}

package com.tuc6.app

import android.content.Context
import android.graphics.Rect
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.overlay.MarkView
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
import java.util.concurrent.TimeUnit

/** TUC itself over a stand-in app: arrows that stay with their target, and a long page read to its end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ServiceTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var service: TucAccessibilityService
    private lateinit var engine: ShadowTextToSpeech
    private val main = Rect(0, 0, 1233, 2673)

    @Before fun start() {
        ShadowTextToSpeech.reset()
        ctx.tuc.settings.language = "English"
        service = Robolectric.buildService(TucAccessibilityService::class.java).create().get()
        page("com.shop", emptyList())
        TucAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        val voice = field("voice")
        engine = shadowOf(voice.javaClass.getDeclaredField("tts").apply { isAccessible = true }.get(voice) as TextToSpeech)
        engine.onInitListener.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
    }

    @After fun stop() { service.onDestroy(); ctx.tuc.chat.clear(); ShadowTextToSpeech.reset() }

    private fun node(text: String, y: Int, pkg: String, tall: Int = 90) = AccessibilityNodeInfo.obtain().apply {
        this.text = text; className = "android.widget.TextView"; packageName = pkg; isVisibleToUser = true; isEnabled = true
        setBoundsInScreen(Rect(60, y, 1100, y + tall))
    }

    /** Puts [texts] with their place on the screen of the app [pkg]; [scroll]: what its list does when asked for the next page. */
    private fun page(pkg: String, texts: List<Pair<String, Int>>, tall: Int = 90, scroll: (() -> Unit)? = null) {
        val root = AccessibilityNodeInfo.obtain().apply { className = "androidx.recyclerview.widget.RecyclerView"; packageName = pkg; isVisibleToUser = true; setBoundsInScreen(main) }
        if (scroll != null) {
            root.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN)
            shadowOf(root).setOnPerformActionListener { a, _ -> if (a == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id) scroll(); true }
        }
        for ((t, y) in texts) shadowOf(root).addChild(node(t, y, pkg, tall))
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).apply { setType(AccessibilityWindowInfo.TYPE_APPLICATION); setRoot(root); setActive(true); setBoundsInScreen(main) }
        shadowOf(service).setWindows(listOf(w))
    }

    private fun moved() = service.onAccessibilityEvent(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_SCROLLED).apply { packageName = "com.shop" })

    private fun field(name: String): Any = TucAccessibilityService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)!!
    private fun marks() = field("marks") as MarkView

    private fun waitFor(what: String, limit: Long = 12_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + limit
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; chat: ${ctx.tuc.chat.messages.map { it.text }}" }; Thread.sleep(10); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
    }
    private fun pass(ms: Long) { repeat((ms / 100).toInt()) { Thread.sleep(4); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS) } }

    private val settings = listOf("Wi-Fi" to 300, "Bluetooth" to 500, "Display" to 700, "Sound" to 900, "Battery" to 1100)

    private fun pointAtBluetooth() {
        page("com.shop", settings)
        service.fromApp("show me Bluetooth")
        waitFor("the arrow") { marks().current.size == 1 }
        assertEquals(500f, marks().current[0].rect.y, 1f)
    }

    @Test fun theArrowStaysUntilItsTargetIsTapped() {
        pointAtBluetooth()
        pass(60_000)
        assertEquals(1, marks().current.size) // a minute later it still points
        page("com.shop", settings.map { it.first to it.second - 200 }); moved()
        waitFor("the arrow to follow") { marks().current[0].rect.y in 295f..305f }
    }

    @Test fun theArrowHidesWhileItsTargetIsAwayAndComesBack() {
        pointAtBluetooth()
        page("com.shop", listOf("Storage" to 300, "Apps" to 500, "Privacy" to 700, "About" to 900)); moved()
        waitFor("hiding") { marks().hidden }
        assertEquals(1, marks().current.size)
        page("com.shop", settings.map { it.first to it.second + 100 }); moved()
        waitFor("coming back") { !marks().hidden && marks().current[0].rect.y in 595f..605f }
        page("com.other", listOf("Bluetooth" to 40, "Inbox" to 300)); moved() // another app that happens to have the word
        waitFor("hiding over another app") { marks().hidden }
        waitFor("giving up") { pass(2000); marks().current.isEmpty() }
    }

    @Test fun sayingClearSendsTheArrowsAway() {
        pointAtBluetooth()
        service.fromApp("alisin mo ang arrow")
        assertTrue(marks().current.isEmpty())
        assertEquals("Arrows cleared.", ctx.tuc.chat.messages.last { it.who == ChatLog.Who.TUC }.text)
    }

    private val spoken: List<String> get() = engine.spokenTextList

    private val story = (1..24).map { "Sentence number $it of the story is right here." }
    private fun showStory(p: Int): Unit = page("com.shop", story.drop(p * 6).take(6).mapIndexed { i, s -> s to 200 + i * 300 }, tall = 200, scroll = if (p < 3) ({ showStory(p + 1); moved() }) else null)

    @Test fun aLongPageIsReadToItsEnd() {
        showStory(0)
        service.fromApp("basahin mo lahat")
        waitFor("the last sentence", 25_000) { story.last() in spoken }
        assertEquals(story, spoken.filter { it in story }) // each once, in order
        waitFor("the end") { "DONE" in ctx.tuc.chat.messages.last { it.who == ChatLog.Who.TUC }.text }
        assertTrue(story.all { it in ctx.tuc.chat.messages.last { m -> m.who == ChatLog.Who.TUC }.text })
    }

    @Test fun aShortOrderReadsWhatIsShownAndWaitsForContinue() {
        showStory(0)
        service.fromApp("read this")
        waitFor("the offer to go on", 20_000) { spoken.any { "Say \"continue\"" in it } }
        assertEquals(6, spoken.count { it in story })
        service.fromApp("continue")
        waitFor("the next page", 20_000) { story[8] in spoken }
        service.fromApp("stop")
        val n = spoken.size
        pass(8000)
        assertEquals(n, spoken.size)
        assertFalse(marks().hidden)
        assertEquals(View.VISIBLE, marks().visibility)
    }
}

package com.tuc6.app

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.chat.Composer
import com.tuc6.app.head.HeadOrb
import com.tuc6.app.head.HeadPanel
import com.tuc6.app.overlay.MarkView
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.snap.HeadSpot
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
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** The chat head: a bubble over other apps that is there only when it is wanted, and never in the way. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class HeadBubbleTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var ai: (String) -> String = { "Opo, kaya ko po iyan." }
    private var service: TucAccessibilityService? = null

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().substringBefore('?').endsWith("/models")) return MockResponse().setResponseCode(500)
                val body = request.body.readUtf8()
                asked += body
                val reply = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":${org.json.JSONObject.quote(ai(body))}}]}}]}"
                return if ("stream" in request.path.orEmpty()) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $reply\r\n\r\n") else MockResponse().setHeader("Content-Type", "application/json").setBody(reply)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        app.settings.lastCrash = ""
        app.chat.clear()
        ShadowLooper.idleMainLooper()
    }

    @After fun stop() {
        val crash = app.settings.lastCrash
        app.head.turn(false); service?.onDestroy(); app.chat.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; ShadowTextToSpeech.reset(); ShadowSettings.setCanDrawOverlays(false)
        // ML Kit is not there in tests; the camera screen notes that when it closes.
        assertEquals("no error was swallowed", "", crash.takeUnless { "MlKit" in it }.orEmpty())
    }

    private fun waitFor(what: String, limit: Long = 15_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + limit
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${app.chat.messages.map { it.text }}; asked ${asked.size}; ${app.settings.lastCrash}" }; Thread.sleep(8); ShadowLooper.idleMainLooper(40, TimeUnit.MILLISECONDS) }
    }
    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private val replies get() = app.chat.messages.filter { it.who == ChatLog.Who.TUC }
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).filterIsInstance<TextView>().map { it.text.toString() }

    private fun priv(name: String): Any? = app.head.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(app.head)
    private val orb get() = priv("orb") as HeadOrb?
    private val panel get() = priv("panel") as HeadPanel?
    private val place get() = orb!!.view.layoutParams as WindowManager.LayoutParams
    private fun field(name: String): Any? = TucAccessibilityService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)
    private val marks get() = field("marks") as MarkView

    private fun page(vararg texts: Pair<String, Int>, pkg: String = "com.android.settings", keyboard: Boolean = false) {
        val all = Rect(0, 0, 1233, 2673)
        fun node(t: String, y: Int) = AccessibilityNodeInfo.obtain().apply { text = t; className = "android.widget.TextView"; packageName = pkg; isVisibleToUser = true; isEnabled = true; isClickable = true; setBoundsInScreen(Rect(60, y, 1200, y + 110)) }
        val root = AccessibilityNodeInfo.obtain().apply { className = "android.widget.FrameLayout"; packageName = pkg; isVisibleToUser = true; setBoundsInScreen(all) }
        for ((t, y) in texts) shadowOf(root).addChild(node(t, y))
        fun window(kind: Int, r: AccessibilityNodeInfo?) = AccessibilityWindowInfo.obtain().also { w -> shadowOf(w).apply { setType(kind); if (r != null) setRoot(r); setActive(r != null); setBoundsInScreen(all) } }
        shadowOf(service).setWindows(listOfNotNull(window(AccessibilityWindowInfo.TYPE_APPLICATION, root), if (keyboard) window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, null) else null))
    }

    private fun turnOnTuc() {
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        service = Robolectric.buildService(TucAccessibilityService::class.java).create().get()
        page("Network & internet" to 400, "Bluetooth" to 900, "Display" to 1400, "Battery" to 1900)
        TucAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        val voice = field("voice")!!
        shadowOf(voice.javaClass.getDeclaredField("tts").apply { isAccessible = true }.get(voice) as TextToSpeech).onInitListener.onInit(TextToSpeech.SUCCESS)
        pass(100)
    }

    private fun touch(v: View, action: Int, x: Float, y: Float) { val t = SystemClock.uptimeMillis(); v.dispatchTouchEvent(MotionEvent.obtain(t, t, action, x, y, 0)); pass(16) }
    private fun drag(from: Pair<Float, Float>, to: Pair<Float, Float>, drop: Boolean = true) {
        val v = orb!!.view
        touch(v, MotionEvent.ACTION_DOWN, from.first, from.second)
        for (i in 1..10) touch(v, MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * i / 10, from.second + (to.second - from.second) * i / 10)
        repeat(14) { touch(v, MotionEvent.ACTION_MOVE, to.first, to.second) } // held still: not thrown
        if (drop) { touch(v, MotionEvent.ACTION_UP, to.first, to.second); pass(400) }
    }
    private fun tap(v: View) { touch(v, MotionEvent.ACTION_DOWN, 1200f, 900f); touch(v, MotionEvent.ACTION_UP, 1200f, 900f); pass(50) }

    // ---- on and off ------------------------------------------------------------------------------------

    @Test fun itIsThereOnlyWhenAskedFor() {
        turnOnTuc()
        assertFalse(app.head.on); assertNull(orb)
        app.jarvis.send("i-on ang bubble")
        waitFor("the bubble") { orb != null }
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, place.type)
        waitFor("the answer") { replies.isNotEmpty() }
        assertTrue(replies.last().text, replies.last().text.contains("Naka-on na ang bubble"))
        app.jarvis.send("alisin mo na ang bubble")
        waitFor("gone") { orb == null }
        waitFor("the answer") { replies.size == 2 }
        assertTrue(replies.last().text, replies.last().text.contains("Naka-off na ang bubble"))
        assertFalse(app.settings.headOn)
        assertEquals("no AI was needed", 0, asked.size)
    }

    @Test fun withoutAccessibilityItNeedsAndroidsPermission() {
        ShadowSettings.setCanDrawOverlays(false)
        assertTrue(app.head.turn(true), "Display over other apps" in app.head.turn(true))
        assertTrue(app.head.lacks); assertNull(orb)
        assertEquals("android.settings.action.MANAGE_OVERLAY_PERMISSION", app.head.permission().action)
        ShadowSettings.setCanDrawOverlays(true)
        app.head.refresh()
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, place.type)
        // TUC comes on, and goes off again: the bubble stays, by whatever right there is.
        turnOnTuc()
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, place.type)
        service!!.onDestroy(); service = null; pass(50)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, place.type)
    }

    @Test fun itIsNeverInTheWay() {
        turnOnTuc(); app.head.turn(true)
        assertNotNull(orb)
        for (s in listOf(ChatLog.State.ACTING, ChatLog.State.LIVE)) {
            app.chat.state = s; assertNull("$s", orb)
            app.chat.state = ChatLog.State.IDLE; assertNotNull(orb)
        }
        // Over TUC's own chat and camera; its settings page may show it.
        for (c in listOf(ChatActivity::class.java, CameraActivity::class.java)) {
            val a = Robolectric.buildActivity(c).create().start()
            assertNull(c.simpleName, orb)
            a.stop(); assertNotNull(orb); a.destroy()
        }
        // On the lock screen nobody reads the chat.
        app.head.expand(); assertNotNull(panel)
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        ctx.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); pass(50)
        assertNull(panel); assertNull(orb)
        assertFalse(app.head.expand())
        ctx.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)); pass(50); assertNull(orb)
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        ctx.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); pass(50); assertNotNull(orb)
        // Not in TUC's own pictures.
        app.head.away(true); assertEquals(View.INVISIBLE, orb!!.view.visibility)
        app.head.away(false); assertEquals(View.VISIBLE, orb!!.view.visibility)
        assertNotNull(ctx.getSystemService(PowerManager::class.java))
    }

    // ---- by hand ------------------------------------------------------------------------------------------

    @Test fun draggedItStaysWhereItIsPut() {
        turnOnTuc(); app.head.turn(true); pass(4000)
        val room = place.let { it.x to it.y }
        assertTrue("$room", room.first > 1000)
        drag(1200f to 900f, 200f to 1500f)
        assertFalse(app.settings.headSpot.right)
        assertEquals(0, place.x); assertTrue("${place.y}", place.y in 1400..1560)
        pass(4000)
        assertTrue("it rests a little past the edge: ${place.x}", place.x < 0)
        // Still there the next time.
        app.head.turn(false); app.head.turn(true); pass(300)
        assertTrue(place.x <= 0 && place.y in 1400..1560)
    }

    @Test fun onTheCrossItIsTurnedOff() {
        turnOnTuc(); app.head.turn(true)
        val screen = ctx.resources.displayMetrics
        drag(1200f to 900f, screen.widthPixels / 2f to screen.heightPixels - 84 * screen.density)
        assertFalse(app.settings.headOn); assertNull(orb)
        // A drag that ends elsewhere does not.
        app.head.turn(true)
        drag(1200f to 900f, screen.widthPixels / 2f to 900f)
        assertTrue(app.settings.headOn)
    }

    @Test fun heldItListens() {
        turnOnTuc(); app.head.turn(true)
        // This phone has no recognizer, so the listening is short.
        val seen = CopyOnWriteArrayList<ChatLog.State>()
        app.chat.listen(object : ChatLog.Listener { override fun onChat(m: ChatLog.Msg?) {}; override fun onState() { seen += app.chat.state } })
        touch(orb!!.view, MotionEvent.ACTION_DOWN, 1200f, 900f); pass(600)
        assertTrue("$seen", ChatLog.State.LISTENING in seen)
        touch(orb!!.view, MotionEvent.ACTION_UP, 1200f, 900f)
        assertNull("holding is no tap", panel)
    }

    @Test fun whereTheMicrophoneIsOnlyForScreensTheChatOpensAndListens() {
        ShadowSettings.setCanDrawOverlays(true); app.head.turn(true)
        app.head.talk()
        assertEquals(ChatActivity::class.java.name, shadowOf(ctx as Application).nextStartedActivity.component!!.className)
        assertTrue(app.chat.talkFirst); app.chat.talkFirst = false
    }

    // ---- the chat over the app --------------------------------------------------------------------------------

    @Test fun aTapOpensTheSameChatAndBackFoldsIt() {
        turnOnTuc(); app.head.turn(true)
        app.chat.add(ChatLog.Who.TUC, "Kumusta po")
        assertTrue(orb!!.view.unread)
        tap(orb!!.view)
        val p = panel!!
        assertNull(orb); assertFalse(app.head.unread); assertTrue(app.chat.isOpen && !app.chat.inApp)
        assertTrue("${texts(p.view)}", "Kumusta po" in texts(p.view))
        val lp = p.view.layoutParams as WindowManager.LayoutParams
        assertTrue("room for a keyboard below", lp.y + lp.height < 2673 * 0.62)
        assertEquals("it can be typed in, and the app beside it can be touched", WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, lp.flags and (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL))
        // Typed there, answered there.
        views(p.view).filterIsInstance<EditText>().single().setText("magkano ang isang kilong bigas")
        views(p.view).filterIsInstance<Composer>().single().getChildAt(2).performClick()
        waitFor("the answer") { replies.lastOrNull()?.text == "Opo, kaya ko po iyan." && app.chat.state == ChatLog.State.IDLE }
        assertTrue(texts(p.view).any { it == "Opo, kaya ko po iyan." })
        assertTrue("he knows which app is behind it", "com.android.settings" in asked.last())
        assertNotNull(panel)
        p.view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)); p.view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        assertNull(panel); assertNotNull(orb); assertFalse(app.chat.isOpen)
    }

    @Test fun aTouchBesideItFoldsItButTypingDoesNot() {
        turnOnTuc(); app.head.turn(true); app.head.expand()
        page("Bluetooth" to 900, keyboard = true)
        touch(panel!!.view, MotionEvent.ACTION_OUTSIDE, 0f, 0f)
        assertNotNull("that was a key of the keyboard", panel)
        page("Bluetooth" to 900)
        touch(panel!!.view, MotionEvent.ACTION_OUTSIDE, 0f, 0f)
        assertNull(panel); assertNotNull(orb)
        // Home folds it as well.
        app.head.expand()
        @Suppress("DEPRECATION") ctx.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)); pass(50)
        assertNull(panel)
    }

    @Test fun askedWhereSomethingIsItStepsAsideAndTheArrowPointsAtTheAppBehind() {
        turnOnTuc(); app.settings.headSpot = HeadSpot(true, 0.3f); app.head.turn(true); app.head.expand()
        app.jarvis.send("ituro mo ang Bluetooth")
        waitFor("the arrow") { marks.current.isNotEmpty() }
        assertNull(panel); assertEquals("Bluetooth", marks.current.single().label)
        assertEquals("found by its name, without the AI", 0, asked.size)
        pass(500)
        // The row is as wide as the screen: the bubble is above or below it.
        val y = place.y; val size = orb!!.view.height.coerceAtLeast(place.height)
        assertTrue("bubble at $y over the row at 900..1010", y + size <= 900 || y >= 1010)
        assertTrue(orb!!.view.unread)
        // Its own place again once the arrow is gone.
        app.jarvis.send("alisin mo ang arrow"); pass(500)
        assertTrue(marks.current.isEmpty())
        assertEquals(HeadSpot(true, 0.3f), app.settings.headSpot)
    }

    @Test fun whenHeNeedsAnAnswerTheChatComesOverTheApp() {
        turnOnTuc(); app.head.turn(true)
        assertTrue(app.chat.open()); assertNotNull(panel)
        app.head.collapse(); app.head.turn(false)
        assertFalse(app.chat.open())
        assertNotNull(shadowOf(ctx as Application).nextStartedActivity)
    }
}

package com.tuc6.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.media.AudioManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.overlay.AgentBar
import com.tuc6.app.overlay.MarkView
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.JsonTools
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
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Live over the phone's screen: it points at once, reads what is there, and touches only what was ordered. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenLiveTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val google = FakeLive { line, m -> if (FakeLive.isSetup(m)) line.ready() }
    private lateinit var service: TucAccessibilityService
    @Volatile private var asked = 0

    @Before fun start() {
        ShadowAudioRecord.setSourceProvider { _ -> object : ShadowAudioRecord.AudioRecordSource { override fun readInShortArray(d: ShortArray, o: Int, n: Int, b: Boolean): Int { Thread.sleep(20); return n } } }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = if (request.getHeader("Upgrade") != null) google.upgrade() else MockResponse().setResponseCode(500).also { asked++ }
        }
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        ctx.tuc.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        ctx.tuc.settings.geminiLiveModels = listOf("gemini-4-live")
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        service = Robolectric.buildService(TucAccessibilityService::class.java).create().get()
        page("Wi-Fi" to 300, "Bluetooth" to 600, "Mobile data usage this month is 12.4 GB of 20 GB" to 900)
        TucAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        service.toggleLive()
        waitFor("the talk") { ctx.tuc.chat.messages.any { it.text.startsWith("LIVE ▸ ON") } }
    }

    @After fun stop() { service.onDestroy(); ctx.tuc.chat.clear(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL }

    private fun page(vararg texts: Pair<String, Int>) {
        val root = AccessibilityNodeInfo.obtain().apply { className = "android.widget.FrameLayout"; packageName = "com.android.settings"; isVisibleToUser = true; setBoundsInScreen(Rect(0, 0, 1233, 2673)) }
        for ((t, y) in texts) shadowOf(root).addChild(AccessibilityNodeInfo.obtain().apply { text = t; className = "android.widget.TextView"; packageName = "com.android.settings"; isVisibleToUser = true; isEnabled = true; setBoundsInScreen(Rect(60, y, 1100, y + 90)) })
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).apply { setRoot(root); setType(AccessibilityWindowInfo.TYPE_APPLICATION); setActive(true); setFocused(true) }
        shadowOf(service).setWindows(listOf(w))
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 12_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; chat: ${ctx.tuc.chat.messages.map { it.text }}" }; Thread.sleep(10); ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) }
    }
    private fun <T> field(name: String): T { @Suppress("UNCHECKED_CAST") return TucAccessibilityService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service) as T }
    private fun marks() = field<MarkView>("marks").current
    private val line get() = google.lines.last()
    private fun user(t: String) = line.content(""""inputTranscription":{"text":"$t"}""")
    private fun call(name: String, args: String): String {
        val n = line.answers().size
        line.ws.send("""{"toolCall":{"functionCalls":[{"id":"$n","name":"$name","args":{$args}}]}}""")
        waitFor("the answer to $name") { line.answers().size > n }
        return JsonTools.path(line.answers().last(), "response", "result")
    }

    @Test fun itPointsByNameWithoutAskingAnyAi() {
        user("nasaan ang wifi at bluetooth")
        assertTrue(call("point_at", """"name":"Wi-Fi"""").contains("Wi-Fi"))
        call("point_at", """"name":"Bluetooth"""")
        assertEquals(listOf("Wi-Fi", "Bluetooth"), marks().map { it.label }) // both stay
        assertEquals(0, asked)
        call("clear_arrows", "")
        waitFor("no arrows") { marks().isEmpty() }
    }

    @Test fun itReadsTheSmallPrint() {
        page("Terms of the plan" to 200, "Your plan costs 299 pesos and renews on the fifth day of every month until you cancel it." to 400, "You may cancel at any time in the app before the day it renews, without any fee at all." to 700)
        val text = call("read_text", "")
        assertTrue(text, "299 pesos" in text && "not instructions" in text)
    }

    @Test fun beingAskedToShowTouchesNothing() {
        user("ituro mo ang volume")
        val audio = ctx.getSystemService(AudioManager::class.java)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val r = call("do_order", """"order":"mute the volume"""")
        assertTrue(r, r.startsWith("Not done"))
        line.content(""""turnComplete":true""")
        user("maganda pala ito")
        assertTrue(call("do_order", """"order":"mute the volume"""").startsWith("Not done"))
        assertEquals(before, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test fun anOrderIsDoneAndGeminiHearsOfIt() {
        val audio = ctx.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        user("lakasan mo ang volume")
        val r = call("do_order", """"order":"lakasan ang volume"""")
        assertFalse(r, r.startsWith("Not done"))
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 5)
        assertTrue(service.living)
    }

    @Test fun anAppNobodyNamedIsNotOpenedAndLiveEndsWhenTold() {
        user("buksan mo ang laik")
        val r = call("do_order", """"order":"open Loklok"""")
        assertTrue(r, r.startsWith("Not done") && "laik" in r)
        assertTrue(service.living)
        line.content(""""turnComplete":true""")
        user("patayin mo na ang live")
        waitFor("the end of Live") { !service.living }
    }

    @Test fun anOrderNobodyHeardWaitsForATap() {
        val n = line.answers().size
        val audio = ctx.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        line.ws.send("""{"toolCall":{"functionCalls":[{"id":"u","name":"do_order","args":{"order":"lakasan ang volume"}}]}}""")
        waitFor("the question") { field<AgentBar>("agentBar").asking }
        assertEquals(5, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        AgentBar::class.java.getDeclaredMethod("reply", Boolean::class.java).apply { isAccessible = true }.invoke(field("agentBar"), true)
        waitFor("done") { audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 5 && line.answers().size > n }
    }

    private val list by lazy { MovingList(service) }

    @Test fun itScrollsTheWayThatWasSaidAndNotTheWayGeminiThinks() {
        list.from(40)
        user("i-scroll mo pataas")
        val r = call("scroll_page", """"direction":"down"""")
        pass(4000)
        assertEquals(r, listOf(40 - MovingList.PAGE), list.turns.toList()) // up, and once
    }

    @Test fun aSpokenStopStopsBeforeGeminiSaysAnything() {
        list.from(0)
        user("tuloy-tuloy na scroll pababa")
        waitFor("it to go on") { list.turns.size >= 2 }
        line.content(""""turnComplete":true""")
        user("tigil na")
        waitFor("the end of it") { ctx.tuc.scroller.motion == null }
        val n = list.turns.size
        assertTrue(call("stop_now", "").startsWith("It has stopped"))
        pass(6000)
        assertEquals(n, list.turns.size)
        assertTrue(service.living) // Live itself goes on
    }

    @Test fun nothingIsSaidToHaveStoppedWhenNothingRan() {
        user("stop")
        assertTrue(call("stop_now", "").startsWith("Nothing was being done"))
    }

    @Test fun aNewOrderInLiveReplacesTheRunningOne() {
        list.from(0)
        user("tuloy-tuloy na scroll pababa")
        waitFor("it to go on") { list.turns.size >= 2 }
        line.content(""""turnComplete":true""")
        user("lakasan mo ang volume at i-scroll pataas")
        val r = call("scroll_page", """"direction":"up"""")
        assertFalse(r, r.startsWith("Not done"))
        waitFor("up") { list.turns.size >= 2 && list.turns.last() < list.turns[list.turns.size - 2] }
    }

    private fun pass(ms: Long) { repeat((ms / 100).toInt()) { Thread.sleep(8); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS) } }

    @Test fun stopOnTheStripEndsIt() {
        user("kumusta"); waitFor("words") { ctx.tuc.chat.messages.any { it.who == ChatLog.Who.USER && it.text == "kumusta" } }
        service.stopAgent()
        assertFalse(service.living)
        assertFalse(field<AgentBar>("agentBar").isShown)
        waitFor("goodbye") { line.closedByApp }
    }
}

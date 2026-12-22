package com.tuc6.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.media.AudioRecord
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.live.LiveTalk
import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveResult
import com.tuc6.core.live.LiveTools
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.JsonTools
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.sin

/** The live talk against a stand-in for Google: it hears, answers, points, and does not fall over when a line ends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveTalkTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private lateinit var google: FakeLive
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var talk: LiveTalk
    @Volatile private var speaking = false
    @Volatile private var whispering = false

    private inner class Seen : LiveTalk.View {
        val states = CopyOnWriteArrayList<LiveTalk.State>()
        val heard = mutableListOf<String>(); val said = mutableListOf<String>()
        val calls = CopyOnWriteArrayList<Pair<LiveMessage.Call, String>>()
        var ended = ""
        override val tools = LiveTools.screen()
        override fun system(apps: List<String>) = "Be brief."
        override suspend fun look() = LiveTalk.Picture(byteArrayOf(1, 2, 3), null)
        override fun does(call: LiveMessage.Call, words: () -> String): LiveResult { calls += call to words(); return LiveResult("The arrow is on ${call.args["name"]}.", quiet = true) }
        override fun state(s: LiveTalk.State) { states += s }
        override fun heard(text: String, first: Boolean) { if (first) heard += text else heard[heard.lastIndex] = text }
        override fun said(text: String, first: Boolean) { if (first) said += text else said[said.lastIndex] = text }
        override fun ended(why: String) { ended = why }
    }
    private val seen = Seen()

    @Before fun start() {
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // A room with a voice in it while [speaking], at the pace of a real microphone.
        ShadowAudioRecord.setSourceProvider { _: AudioRecord ->
            object : ShadowAudioRecord.AudioRecordSource {
                private var at = 0
                private val r = java.util.Random(1)
                private val high = com.tuc6.core.hear.Biquad.highPass(700f)
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(10)
                    for (i in 0 until size) { data[offset + i] = (if (speaking) 5000 * sin(at * 0.07) else if (whispering) high.next(r.nextGaussian().toFloat()) * 30.0 * (0.6 + 0.4 * sin(at * 0.0016)) else (at * 7919 % 21) - 10.0).toInt().toShort(); at++ }
                    return size
                }
            }
        }
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        ctx.tuc.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        ctx.tuc.settings.geminiLiveModels = listOf("gemini-4-live", "gemini-3.8-live", "gemini-3.5-transcribe-live")
        ctx.tuc.settings.geminiLiveModel = "gemini-4-live"
    }

    @After fun stop() { if (::talk.isInitialized) talk.stop(); scope.cancel(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL }

    private fun open(on: (FakeLive.Line, kotlinx.serialization.json.JsonElement) -> Unit) {
        google = FakeLive(on)
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse = google.upgrade() }
        talk = LiveTalk(ctx, scope, seen).also { it.start() }
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 12_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what (states ${seen.states}, ended \"${seen.ended}\", lines ${google.lines.map { it.model }})" }; Thread.sleep(10); ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) }
    }
    private val voice = Base64.getEncoder().encodeToString(ByteArray(4800))

    @Test fun itHearsAnswersAndPoints() {
        open { line, m ->
            if (FakeLive.isSetup(m)) { Thread.sleep(150); line.ready() }
        }
        waitFor("sound and a picture") { google.lines.firstOrNull()?.let { it.sounds().size > 8 && it.pictures().isNotEmpty() } == true }
        val line = google.lines.single()
        assertTrue(line.sounds().size >= 8) // also what was said before the line was ready
        assertEquals("gemini-4-live", line.model)
        assertEquals("fil-PH", JsonTools.path(line.setup, "inputAudioTranscription", "languageCodes", 0))
        line.content(""""inputTranscription":{"text":"ituro mo "}"""); line.content(""""inputTranscription":{"text":"ang Wi-Fi"}""")
        line.content(""""modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$voice"}}]},"outputTranscription":{"text":"Here it is."}""")
        line.ws.send("""{"toolCall":{"functionCalls":[{"id":"c1","name":"point_at","args":{"name":"Wi-Fi"}}]}}""")
        waitFor("the arrow's answer") { line.answers().isNotEmpty() }
        assertEquals("c1", JsonTools.path(line.answers().single(), "id"))
        assertEquals("ituro mo ang Wi-Fi", seen.calls.single().second) // the user's own words decide what may be done
        waitFor("words") { seen.said == listOf("Here it is.") && seen.heard == listOf("ituro mo ang Wi-Fi") }
        assertTrue(LiveTalk.State.ANSWERING in seen.states)
        line.content(""""turnComplete":true""")
        line.content(""""inputTranscription":{"text":"salamat"}""")
        waitFor("the next turn") { seen.heard == listOf("ituro mo ang Wi-Fi", "salamat") }
    }

    @Test fun aWhisperGoesOutLoudEnoughButTheRoomDoesNot() {
        open { line, m -> if (FakeLive.isSetup(m)) line.ready() }
        waitFor("the room") { (google.lines.firstOrNull()?.sounds()?.size ?: 0) > 30 }
        val room = google.lines.single().loudest()
        whispering = true
        val before = google.lines.single().sounds().size
        waitFor("a whisper") { google.lines.single().sounds().size > before + 40 }
        val whisper = google.lines.single().loudest()
        assertTrue("room $room, whisper $whisper", whisper > 700 && whisper > room * 4)
    }

    @Test fun oldWordsAreNoOrderForLater() {
        open { line, m -> if (FakeLive.isSetup(m)) line.ready() }
        waitFor("the line") { LiveTalk.State.LISTENING in seen.states }
        val line = google.lines.single()
        line.content(""""inputTranscription":{"text":"buksan ang YouTube"}"""); line.content(""""outputTranscription":{"text":"Done."},"turnComplete":true""")
        line.ws.send("""{"toolCall":{"functionCalls":[{"id":"x","name":"do_order","args":{"order":"open YouTube"}}]}}""")
        waitFor("the call") { seen.calls.isNotEmpty() }
        assertEquals("", seen.calls.single().second)
    }

    @Test fun aRefusedSetupIsTriedWithLessAndAMissingModelIsReplaced() {
        open { line, m ->
            if (FakeLive.isSetup(m)) when {
                line.model == "gemini-4-live" && line.number == 0 -> line.ws.close(1007, "Request contains an invalid argument.")
                line.model == "gemini-4-live" -> line.ws.close(1008, "models/gemini-4-live is not found for API version v1beta")
                else -> line.ready()
            }
        }
        waitFor("a model that works") { LiveTalk.State.LISTENING in seen.states }
        assertEquals(listOf("gemini-4-live", "gemini-4-live", "gemini-3.8-live"), google.lines.map { it.model })
        assertTrue(JsonTools.at(google.lines[1].setup, "realtimeInputConfig") == null && JsonTools.at(google.lines[1].setup, "sessionResumption") != null)
        assertEquals("", seen.ended)
    }

    @Test fun theTalkGoesOnWhenGoogleHangsUp() {
        open { line, m ->
            if (FakeLive.isSetup(m)) line.ready()
        }
        waitFor("the line") { LiveTalk.State.LISTENING in seen.states }
        val first = google.lines.single()
        first.ws.send("""{"sessionResumptionUpdate":{"newHandle":"talk-1","resumable":true}}""")
        first.content(""""outputTranscription":{"text":"Hello."},"turnComplete":true""")
        waitFor("words") { seen.said.isNotEmpty() }
        // Told in advance: changed over at the end of the turn, before the cut.
        first.ws.send("""{"goAway":{"timeLeft":"50s"}}""")
        first.content(""""outputTranscription":{"text":"More."}"""); first.content(""""turnComplete":true""")
        waitFor("a second line") { google.lines.size == 2 && google.lines[1].sounds().isNotEmpty() }
        assertEquals("talk-1", JsonTools.path(google.lines[1].setup, "sessionResumption", "handle"))
        // Not told: it hangs up, and waits for the app to hang up too.
        google.lines[1].ws.close(1011, "Internal error encountered.")
        waitFor("a third line") { google.lines.size == 3 && google.lines[2].sounds().isNotEmpty() }
        assertEquals("talk-1", JsonTools.path(google.lines[2].setup, "sessionResumption", "handle"))
        assertEquals("gemini-4-live", google.lines[2].model)
        assertEquals("", seen.ended)
    }

    @Test fun aModelThatOpensButDiesIsReplaced() {
        open { line, m ->
            if (FakeLive.isSetup(m)) { line.ready(); if (line.model == "gemini-4-live") line.ws.close(1011, "Internal error encountered.") }
        }
        waitFor("the other model") { google.lines.size == 2 && google.lines[1].sounds().isNotEmpty() }
        assertEquals("gemini-3.8-live", google.lines[1].model)
    }

    @Test fun whenEveryModelIsUsedUpItSaysSo() {
        open { line, m -> if (FakeLive.isSetup(m)) line.ws.close(1011, "You exceeded your current quota, please check your plan and billing details.") }
        waitFor("the end") { seen.ended.isNotEmpty() }
        assertTrue(seen.ended, "free limit" in seen.ended)
        assertEquals(2, google.lines.size)
    }

    @Test fun afterStopNothingIsSentAnyMore() {
        open { line, m -> if (FakeLive.isSetup(m)) line.ready() }
        waitFor("the line") { google.lines.firstOrNull()?.sounds()?.isNotEmpty() == true }
        talk.stop()
        waitFor("goodbye") { google.lines.single().closedByApp }
        val n = google.lines.single().got.size
        Thread.sleep(300)
        assertEquals(n, google.lines.single().got.size)
        assertEquals("", seen.ended)
    }
}

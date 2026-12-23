package com.tuc6.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.agent.WhyOff
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.voice.Voice
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** "Kumusta" with one model's free limit used up, a voice the recognizer stumbles over, and why TUC went off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FastAndHearingTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val asked = CopyOnWriteArrayList<String>()
    private val status = HashMap<String, Int>()
    private lateinit var server: MockWebServer

    @Before fun start() {
        app.settings.language = "English"
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                if (path.endsWith("/models")) return MockResponse().setBody(
                    listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.8-pro").joinToString(",", """{"models":[""", "]}") { """{"name":"models/$it","supportedGenerationMethods":["generateContent"]}""" })
                val model = path.substringAfterLast('/').substringBefore(':')
                asked += model
                val code = status[model] ?: 200
                if (code != 200) return MockResponse().setResponseCode(code).setBody("""{"error":{"code":$code,"message":"You exceeded your current quota","details":[{"retryDelay":"30s"}]}}""")
                fun piece(t: String) = """{"candidates":[{"content":{"parts":[{"text":"$t"}]}}]}"""
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: ${piece("I am fine, ")}\r\n\r\ndata: ${piece("thank you!")}\r\n\r\n")
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
    }

    @After fun stop() { server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) {
            check(System.currentTimeMillis() < end) { "never happened: $what" }
            Thread.sleep(20)
            ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
        }
    }

    private fun answer(q: String): String {
        val before = app.chat.messages.size
        app.jarvis.send(q)
        waitFor("answer") { app.chat.messages.size >= before + 2 && app.chat.state == ChatLog.State.IDLE && app.chat.messages.lastOrNull()?.let { it.who == ChatLog.Who.TUC && !it.text.startsWith("⟳") } == true }
        return app.chat.messages.last().text
    }

    @Test fun kumustaIsAnsweredThoughTheFirstModelIsUsedUp() {
        app.settings.geminiModels = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")
        status["gemini-3.5-flash-lite"] = 429
        assertEquals("I am fine, thank you!", answer("Kumusta"))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), asked.toList())
        answer("Kumusta ulit")
        assertEquals("gemini-3.8-flash", asked[2]) // the used-up one is not asked again
        assertEquals(3, asked.size)
    }

    @Test fun whoSignedInBeforeGetsTheListWithoutSigningInAgain() {
        app.settings.geminiCheckedAt = System.currentTimeMillis()
        assertEquals("I am fine, thank you!", answer("Kumusta")) // no list yet: Google's own names stand in
        assertEquals(GeminiModels.LITE_ALIAS, asked.single())
        GeminiSetup.refreshIfStale(app.settings)
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.8-pro"), app.settings.geminiModels)
    }

    @Test fun usedUpEverywhereSaysWhenToTryAgain() {
        app.settings.geminiModels = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")
        status["gemini-3.5-flash-lite"] = 429; status["gemini-3.8-flash"] = 429
        val said = answer("Kumusta")
        assertTrue(said, "on every model" in said && Regex("Try again in \\d+ seconds").containsMatchIn(said))
    }

    // ---- hearing ------------------------------------------------------------------------------------

    private val heard = mutableListOf<String>()
    private var ready = 0
    private var error = ""

    private fun listen() {
        val service = ComponentName(ctx, "Recognizer")
        shadowOf(ctx.packageManager).addServiceIfNotPresent(service)
        shadowOf(ctx.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        Voice(ctx).listen(onReady = { ready++ }, onError = { error = it }) { heard += it }
        ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
    }

    private fun mic(): ShadowSpeechRecognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    private fun words(t: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(t)) }

    @Test fun aFalseStartIsTriedAgainAndTheChimeSoundsOnce() {
        listen()
        mic().triggerOnReadyForSpeech(Bundle())
        mic().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        mic().triggerOnReadyForSpeech(Bundle())
        mic().triggerOnResults(words("ituro ang Google"))
        assertEquals(listOf("ituro ang Google"), heard)
        assertEquals(1, ready)
        assertEquals("", error)
    }

    @Test fun wordsItHeardButCouldNotConfirmStillCount() {
        listen()
        mic().triggerOnPartialResults(words("buksan ang YouTube"))
        mic().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(listOf("buksan ang YouTube"), heard)
    }

    @Test fun theFinalWordingIsNotWaitedForLong() {
        listen()
        mic().triggerOnPartialResults(words("i-on ang flashlight"))
        mic().triggerOnEndOfSpeech()
        ShadowLooper.idleMainLooper(1300, TimeUnit.MILLISECONDS)
        assertEquals(listOf("i-on ang flashlight"), heard)
    }

    @Test fun silenceTwiceIsReportedInPlainWords() {
        listen()
        mic().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        mic().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        assertEquals("I did not hear you.", error)
    }

    @Test fun jarvisHearsHisNameWithAccessibilityOff() {
        app.settings.geminiModels = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")
        val service = ComponentName(ctx, "Recognizer")
        shadowOf(ctx.packageManager).addServiceIfNotPresent(service)
        shadowOf(ctx.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        app.settings.wakeOn = true
        assertNull(app.jarvis.ear) // nothing on the screen and no notification: the microphone is left alone
        val chat = Robolectric.buildActivity(ChatActivity::class.java).setup()
        // No on-device model on this computer, so the ear falls back to the (stand-in) speech recognizer.
        waitFor("listening for the name") { app.jarvis.ear?.engine?.contains("recognizer") == true && ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null }
        val nameEar = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        waitFor("recognizer started") { shadowOf(nameEar).lastRecognizerIntent != null }
        shadowOf(nameEar).triggerOnPartialResults(words("Jarvis"))
        waitFor("listening for the order") { ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== nameEar }
        assertEquals(ChatLog.State.LISTENING, app.chat.state)
        mic().triggerOnPartialResults(words("kumusta"))
        assertEquals("kumusta", app.chat.heard)
        mic().triggerOnResults(words("kumusta ka"))
        waitFor("answer") { app.chat.messages.lastOrNull()?.text == "I am fine, thank you!" }
        assertEquals("kumusta ka", app.chat.messages.first().text)
        app.settings.wakeOn = false
        waitFor("ear off") { app.jarvis.ear == null }
        chat.pause()
    }

    // ---- why TUC went off -------------------------------------------------------------------------------

    @Test fun theChatCanSayWhyTucWentOff() {
        assertNull(WhyOff.last(ctx))
        val am = shadowOf(ctx.getSystemService(ActivityManager::class.java))
        fun ended(reason: Int) = am.addApplicationExitInfo(ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
            .setProcessName(ctx.packageName).setReason(reason).setTimestamp(System.currentTimeMillis() - 60_000).build())
        ended(ApplicationExitInfo.REASON_PERMISSION_CHANGE)
        assertNull(WhyOff.last(ctx))
        ended(ApplicationExitInfo.REASON_USER_REQUESTED)
        assertTrue("force-stopped" in WhyOff.last(ctx)!!)
    }
}

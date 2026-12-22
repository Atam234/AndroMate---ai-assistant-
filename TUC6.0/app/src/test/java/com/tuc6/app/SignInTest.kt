package com.tuc6.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatActivity
import com.tuc6.core.llm.GeminiModels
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.CopyOnWriteArrayList

/** Signing in from the copied key to "Signed in", through the real screens, against a stand-in for Google's server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SignInTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val clip get() = ctx.getSystemService(ClipboardManager::class.java)
    private val s get() = ctx.tuc.settings
    private val key = "AQ." + "Ab8RN6JfakeFAKEfake_FAKE-fakeFAKEfakeFAKEfakeFAKEORRg"
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var server: MockWebServer

    /** Per model: the HTTP status it answers with (200 when not named). */
    private val answers = HashMap<String, Int>()

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                val list = path.endsWith("/models")
                val model = path.substringAfterLast('/').substringBefore(':')
                val code = if (request.getHeader("x-goog-api-key") != key) 401 else if (list) 200 else { asked += model; answers[model] ?: 200 }
                return MockResponse().setResponseCode(code).setBody(when {
                    code != 200 -> """{"error":{"code":$code,"message":"${if (code == 401) "API key not valid. Please pass a valid API key." else "Quota exceeded, limit: 0"}"}}"""
                    list -> """{"models":[{"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-3.8-pro","supportedGenerationMethods":["generateContent"]}]}"""
                    else -> """{"candidates":[{"content":{"parts":[{"text":"OK"}]},"finishReason":"STOP"}]}"""
                })
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
    }

    @After fun stop() { server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL }

    private fun copy(t: String) = clip.setPrimaryClip(ClipData.newPlainText("", t))

    private fun texts(v: View): List<TextView> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull(v as? TextView)
    private fun press(a: android.app.Activity, label: String) = texts(a.window.decorView).first { it.text.toString().equals(label, ignoreCase = true) }.performClick()
    private fun shows(a: android.app.Activity, t: String) = texts(a.window.decorView).any { t in it.text }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) {
            check(System.currentTimeMillis() < end) { "never happened: $what" }
            Thread.sleep(20)
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    @Test fun pasteTheKeySignsIn() {
        copy(key)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        press(a, "Paste the key")
        waitFor("signed in") { shows(a, "Signed in with Google") }
        assertTrue(s.geminiReady)
        assertEquals(key, s.brain.apiKey)
        assertEquals("gemini-3.8-flash", s.brain.model)
        assertFalse(clip.hasPrimaryClip()) // the key is not left on the clipboard
        a.finish() // onPause saves the fields: they must not undo the sign-in
        assertEquals(key, ctx.tuc.settings.brain.apiKey)
    }

    @Test fun comingBackFromAiStudioSignsIn() {
        s.googleSignInAt = System.currentTimeMillis()
        copy(key)
        val c = Robolectric.buildActivity(ChatActivity::class.java).setup()
        c.get().onWindowFocusChanged(true)
        waitFor("signed in") { s.geminiReady }
        assertEquals(key, s.brain.apiKey)
    }

    @Test fun proWithoutFreeQuotaFallsBackToFlash() {
        answers["gemini-3.8-pro"] = 429
        s.geminiTier = GeminiModels.Tier.SMART
        val said = GeminiSetup.connect(s, key)
        assertEquals("gemini-3.8-flash", s.brain.model)
        assertTrue(said, "Pro is not free" in said)
        assertEquals(listOf("gemini-3.8-pro", "gemini-3.8-flash"), asked.toList())
    }

    @Test fun aGoodKeyIsKeptWhenTheLimitIsUsedUp() {
        answers["gemini-3.8-flash"] = 429; answers["gemini-flash-latest"] = 429
        val said = GeminiSetup.connect(s, key)
        assertTrue(s.geminiReady)
        assertTrue(said, "did not answer the test yet" in said && "quota" in said)
    }

    @Test fun aRefusedKeySaysWhatGoogleSaidAndCanBeTriedAgain() {
        val bad = key.dropLast(4) + "XXXX"
        copy(bad)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        press(a, "Paste the key")
        waitFor("refused") { shows(a, "Google did not accept this key (error 401): API key not valid") }
        assertFalse(s.geminiReady)
        assertTrue(clip.hasPrimaryClip())
    }

    @Test fun somethingElseCopiedSaysSo() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        press(a, "Paste the key")
        assertTrue(shows(a, "Nothing is copied"))
        copy("just some words I copied")
        press(a, "Paste the key")
        assertTrue(shows(a, "is not a key"))
    }
}

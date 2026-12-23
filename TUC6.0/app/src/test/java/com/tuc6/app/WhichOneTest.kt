package com.tuc6.app

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.voice.Names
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
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** "Buksan ang live" opens Live; a name that is not clear is asked about, never guessed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WhichOneTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val chat get() = ctx.tuc.chat
    private val server = MockWebServer()
    private val google = FakeLive { line, m -> if (FakeLive.isSetup(m)) line.ready() }
    @Volatile private var asked = 0
    private var service: TucAccessibilityService? = null

    @Before fun start() {
        ShadowAudioRecord.setSourceProvider { _ -> object : ShadowAudioRecord.AudioRecordSource { override fun readInShortArray(d: ShortArray, o: Int, n: Int, b: Boolean): Int { Thread.sleep(20); return n } } }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = if (request.getHeader("Upgrade") != null) google.upgrade() else MockResponse().setResponseCode(500).also { asked++ }
        }
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        ctx.tuc.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        ctx.tuc.settings.geminiLiveModels = listOf("gemini-4-live")
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        installed("com.loklok", "Loklok"); installed("com.google.android.youtube", "YouTube")
        chat.clear()
        Names.forget(); Names.warm(ctx)
        waitFor("app names") { "Loklok" in Names.now().apps }
    }

    @After fun stop() { service?.onDestroy(); chat.clear(); Names.forgetLearned(ctx); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL }

    private fun turnOn() {
        service = Robolectric.buildService(TucAccessibilityService::class.java).create().get()
        TucAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
    }

    private fun installed(pkg: String, name: String) {
        val app = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = name; enabled = true; flags = ApplicationInfo.FLAG_INSTALLED }
        val pm = shadowOf(ctx.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = app })
        pm.addOrUpdateActivity(ActivityInfo().apply { packageName = pkg; this.name = "$pkg.Main"; applicationInfo = app; nonLocalizedLabel = name; exported = true })
        pm.addIntentFilterForActivity(ComponentName(pkg, "$pkg.Main"), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${chat.messages.map { it.text }}" }; Thread.sleep(10); ShadowLooper.idleMainLooper(40, TimeUnit.MILLISECONDS) }
    }
    private fun pass() = repeat(20) { Thread.sleep(8); ShadowLooper.idleMainLooper(60, TimeUnit.MILLISECONDS) }
    private fun opened(): List<String?> = generateSequence { shadowOf(ctx as Application).nextStartedActivity }.map { it.component?.packageName ?: it.`package` }.toList()
    private val last get() = chat.messages.last { it.who == ChatLog.Who.TUC }.text

    @Test fun buksanAngLiveOpensLive() {
        turnOn(); opened()
        for (t in listOf("buksan ang live", "Jarvis, buksan mo ang live")) {
            ctx.tuc.jarvis.send(t)
            waitFor("Live") { service!!.living }
            assertTrue(opened().none { it == "com.loklok" })
            ctx.tuc.jarvis.send("patayin ang live")
            waitFor("no Live") { !service!!.living }
            pass()
        }
        assertEquals("⚡ Naka-off na ang Live.", last)
        assertEquals(0, asked)
    }

    @Test fun liveDoesNotHearTucSayThatItIsOn() {
        turnOn()
        val voice = TucAccessibilityService::class.java.getDeclaredField("voice").apply { isAccessible = true }.get(service)
        val tts = voice.javaClass.getDeclaredField("tts").apply { isAccessible = true }.get(voice) as android.speech.tts.TextToSpeech
        shadowOf(tts).onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        ctx.tuc.jarvis.send("buksan ang live", spoken = true)
        waitFor("Live") { service!!.living && chat.messages.any { "Naka-on na ang Live" in it.text } }
        pass()
        assertTrue(shadowOf(tts).spokenTextList.toString(), shadowOf(tts).spokenTextList.none { "Live" in it })
        // Once it is off, it says so.
        ctx.tuc.jarvis.send("patayin ang live", spoken = true)
        waitFor("the word that it is off") { shadowOf(tts).spokenTextList.any { "Naka-off" in it } }
    }

    @Test fun withoutAccessibilityItSaysWhatIsMissing() {
        ctx.tuc.jarvis.send("buksan mo ang live")
        waitFor("a word about it") { chat.messages.any { it.who == ChatLog.Who.TUC } }
        assertTrue(last, last.startsWith("⚡ Nakikita ng Live ang screen mo"))
        assertEquals(0, asked)
    }

    @Test fun anUnclearNameIsAskedAboutAndRemembered() {
        opened()
        ctx.tuc.jarvis.send("buksan ang laklik")
        waitFor("the question") { chat.choice != null }
        assertEquals(listOf("Loklok"), chat.choice!!.choices)
        assertEquals("Ang dinig ko po ay \"laklik\". Alin po rito?", last)
        assertTrue(opened().isEmpty()) // nothing is opened before the answer
        ctx.tuc.jarvis.send("loklok")
        waitFor("Loklok") { "com.loklok" in opened() }
        assertNull(chat.choice)
        // The next time it knows.
        assertEquals(mapOf("laklik" to "Loklok"), ctx.tuc.settings.namesLearned)
        assertEquals("buksan ang Loklok", com.tuc6.core.hear.Hearing.repair("buksan ang laklik", Names.now()))
        assertEquals(0, asked)
    }

    @Test fun noneOfThemAndANewOrder() {
        opened()
        ctx.tuc.jarvis.send("buksan ang laklik")
        waitFor("the question") { chat.choice != null }
        ctx.tuc.jarvis.send("hindi")
        waitFor("no question") { chat.choice == null }
        assertEquals("Sige po, sabihin ulit kung ano ang bubuksan.", last)
        ctx.tuc.jarvis.send("buksan ang laklik")
        waitFor("the question again") { chat.choice != null }
        ctx.tuc.jarvis.send("buksan ang YouTube") // something else is wanted
        waitFor("YouTube") { "com.google.android.youtube" in opened() }
        pass()
        assertNull(chat.choice)
        assertTrue(ctx.tuc.settings.namesLearned.isEmpty())
    }

    @Test fun twoWaysOfHearingItAreAskedAbout() {
        turnOn(); opened()
        ctx.tuc.jarvis.doubt("buksan ang Loklok", listOf("Live", "Loklok"))
        ctx.tuc.jarvis.send("buksan ang Loklok", spoken = true)
        waitFor("the question") { chat.choice != null }
        assertTrue(opened().none { it == "com.loklok" })
        chat.pick(chat.choice!!, "Live") // the button
        waitFor("Live") { service!!.living }
        assertTrue(opened().none { it == "com.loklok" })
        assertTrue(ctx.tuc.settings.namesLearned.isEmpty()) // Loklok still means Loklok
    }
}

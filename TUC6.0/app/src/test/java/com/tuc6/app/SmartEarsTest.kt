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
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.RecognitionService
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.voice.Names
import com.tuc6.app.voice.SmartEars
import com.tuc6.app.voice.Voice
import com.tuc6.core.hear.NoiseFloor
import com.tuc6.core.hear.Tape
import com.tuc6.core.llm.GeminiModels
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** An order recorded after "Jarvis", written down by (a stand-in for) Gemini and matched with this phone's apps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartEarsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val bodies = CopyOnWriteArrayList<String>()
    @Volatile private var says = "buksan ang pesbuk"
    @Volatile private var code = 200
    private lateinit var server: MockWebServer
    private val heard = mutableListOf<String>()
    private var ready = 0
    private var again = 0
    private var error = ""

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                if (code != 200) return MockResponse().setResponseCode(code).setBody("""{"error":{"code":$code,"message":"no"}}""")
                val piece = """{"candidates":[{"content":{"parts":[{"text":"$says"}]}}]}"""
                return if ("alt=sse" in request.path.orEmpty()) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $piece\r\n\r\n")
                else MockResponse().setBody(piece)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        ctx.tuc.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        installed("com.facebook.katana", "Facebook"); installed("com.google.android.youtube", "YouTube")
        SmartEars.forgive()
        internet(true)
        val service = ComponentName(ctx, "Recognizer")
        shadowOf(ctx.packageManager).addServiceIfNotPresent(service)
        shadowOf(ctx.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        Names.warm(ctx)
        waitFor("app names") { "Facebook" in Names.now().apps }
    }

    @After fun stop() { server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; SmartEars.forgive() }

    private fun installed(pkg: String, name: String) {
        val app = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = name; enabled = true; flags = ApplicationInfo.FLAG_INSTALLED }
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = app })
        shadowOf(ctx.packageManager).addOrUpdateActivity(ActivityInfo().apply { packageName = pkg; this.name = "$pkg.Main"; applicationInfo = app; nonLocalizedLabel = name; exported = true })
        shadowOf(ctx.packageManager).addIntentFilterForActivity(ComponentName(pkg, "$pkg.Main"), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun internet(on: Boolean) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (on) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what" }; Thread.sleep(20); ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) }
    }

    private fun sound(ms: Int, voice: Float = 0f): ShortArray {
        val r = Random(ms)
        return ShortArray(ms * 16) { i -> ((r.nextFloat() - 0.5f) * 40 + voice * 32767 * sin(2 * PI * 180 * i / 16000) * (0.6 + 0.4 * sin(2 * PI * 4 * i / 16000))).toInt().toShort() }
    }

    /** Says an order into [tape] the way the wake ear does, 100 ms at a time. */
    private fun say(tape: Tape, order: ShortArray) { var i = 0; while (i + 1600 <= order.size && tape.add(order.copyOfRange(i, i + 1600), 1600)) i += 1600 }

    private fun listen(tape: Tape?) = Voice(ctx).listen(onReady = { ready++ }, onError = { error = it }, onAgain = { again++ }, tape = tape) { heard += it }

    private fun afterTheName() = Tape(NoiseFloor().also { it.add(-60f, 20) }, sound(500, voice = 0.2f))

    @Test fun theOrderIsUnderstoodByItsSound() {
        assertTrue(SmartEars.usable(ctx))
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(1200, voice = 0.2f) + sound(2000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("buksan ang Facebook"), heard)
        assertEquals("", error)
        val sent = bodies.single().replace("\\/", "/")
        assertTrue("audio/wav" in sent && "UklGR" in sent) // a WAV file ("RIFF")
        assertTrue("Facebook" in sent && "YouTube" in sent) // Gemini is told what is on this phone
        assertEquals(0, ready) // said in one breath: no chime in the middle of it
    }

    @Test fun theNameAloneGetsAChimeAndIsNotAnOrder() {
        says = "Jarvis."
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(200))
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        assertEquals(1, ready)
        say(tape, sound(600) + sound(700, voice = 0.2f) + sound(2000))
        waitFor("an end") { heard.isNotEmpty() || error.isNotEmpty() }
        assertTrue(heard.isEmpty())
        assertEquals("I did not hear you.", error)
    }

    @Test fun silenceIsNeverSent() {
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(9000))
        waitFor("an end") { error.isNotEmpty() }
        assertTrue(bodies.isEmpty() && heard.isEmpty())
    }

    @Test fun whenGeminiCannotListenThePhoneDoes() {
        code = 500
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(1200, voice = 0.2f) + sound(2000))
        waitFor("the phone's recognizer") { again == 1 }
        assertFalse(SmartEars.usable(ctx)) // for a while the phone hears at once, without trying Gemini first
        assertEquals("", error)
    }

    @Test fun turnedOffNothingIsRecorded() {
        internet(false)
        assertFalse(SmartEars.usable(ctx))
        internet(true)
        assertTrue(SmartEars.usable(ctx))
        ctx.tuc.settings.smartEars = false
        assertFalse(SmartEars.usable(ctx))
        ctx.tuc.settings.smartEars = true
        ctx.tuc.settings.brain = ctx.tuc.settings.brain.copy(apiKey = "")
        assertFalse(SmartEars.usable(ctx))
    }
}

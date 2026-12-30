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
import com.tuc6.app.voice.HowSaid
import com.tuc6.app.voice.PhoneEar
import com.tuc6.app.voice.QuickEar
import com.tuc6.app.voice.Voice
import com.tuc6.core.hear.Biquad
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
    /** What it says the first times, before [says]. */
    private val firstSays = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile private var code = 200
    /** Seconds before it answers. */
    @Volatile private var slow = 0L
    /** Google's live speech-to-text; null: it does not exist for this key. */
    @Volatile private var writer: FakeLive? = null
    private lateinit var server: MockWebServer
    private val heard = mutableListOf<String>()
    private var ready = 0
    private var again = 0
    private var error = ""

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Upgrade") != null) return writer?.upgrade() ?: MockResponse().setResponseCode(404)
                bodies += request.body.readUtf8()
                if (code != 200) return MockResponse().setResponseCode(code).setBody("""{"error":{"code":$code,"message":"no"}}""")
                val piece = """{"candidates":[{"content":{"parts":[{"text":"${firstSays.poll() ?: says}"}]}}]}"""
                return if ("alt=sse" in request.path.orEmpty()) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $piece\r\n\r\n").setHeadersDelay(slow, TimeUnit.SECONDS)
                else MockResponse().setBody(piece)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        ctx.tuc.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        installed("com.facebook.katana", "Facebook"); installed("com.google.android.youtube", "YouTube"); installed("com.loklok", "Loklok")
        SmartEars.forgive()
        internet(true)
        writer = null
        val service = ComponentName(ctx, "Recognizer")
        shadowOf(ctx.packageManager).addServiceIfNotPresent(service)
        shadowOf(ctx.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        Names.forget(); Names.warm(ctx)
        waitFor("app names") { "Facebook" in Names.now().apps }
    }

    @After fun stop() { com.tuc6.app.voice.EarPack.all.forEach { it.remove(ctx) }; PhoneEar.forgive(); QuickEar.forgive(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL; SmartEars.forgive() }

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

    private val shown = mutableListOf<String>()
    private fun listen(tape: Tape?) = Voice(ctx).listen(onReady = { ready++ }, onPartial = { shown += it }, onError = { error = it }, onAgain = { again++ }, tape = tape) { heard += it }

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
        assertTrue("Loklok" !in sent) // Gemini is not told which apps there are: it would hear one in every unclear word
        assertEquals(0, ready) // said in one breath: no chime in the middle of it
    }

    /** [ms] of a room, with a whisper in it: breath in syllables, no voice, as soft as a phone hears it at arm's length. */
    private fun breath(ms: Int): ShortArray {
        val r = java.util.Random(ms.toLong()); val high = Biquad.highPass(700f)
        return ShortArray(ms * 16) { i -> (high.next(r.nextGaussian().toFloat()) * 26 * (0.55 + 0.45 * sin(2 * PI * 4 * i / 16000)) + r.nextGaussian() * 2.5).toInt().toShort() }
    }
    private fun room(ms: Int) = java.util.Random(5).let { r -> ShortArray(ms * 16) { (r.nextGaussian() * 2.5).toInt().toShort() } }

    @Test fun aWhisperedOrderIsHeard() {
        val google = writes("puksan ang", "puksan ang pesbuk")
        HowSaid.said(whispered = false)
        listen(Tape().also { whispered = it })
        say(whispered, room(800) + breath(1300))
        waitFor("the words so far") { shown.isNotEmpty() }
        assertTrue(whispered.whisper)
        say(whispered, room(3000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("$error, seen $shown", listOf("buksan ang Facebook"), heard)
        assertTrue(SmartEars.last, "a whisper" in SmartEars.last)
        assertEquals(com.tuc6.core.hear.Sound.How.WHISPER, HowSaid.now)
        // It went out loud enough to be understood, some thirty times louder than it came in.
        val loudest = google.lines.single().loudest()
        assertTrue("$loudest", loudest > 1500)
    }
    private lateinit var whispered: Tape

    /** What happened on the phone: "buksan ang live" was answered with "Oo, bubuksan ko ang Loklok", and that was taken for the order. */
    @Test fun whatGeminiAnswersIsNotTakenForTheOrder() {
        firstSays += "Oo, bubuksan ko ang Loklok."
        says = "buksan ang layb"
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(1200, voice = 0.02f) + sound(2000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("buksan ang Live"), heard)
        assertEquals(2, bodies.size)
        // Written so by the live line: the sound itself is heard again.
        heard.clear(); bodies.clear(); says = "HEARD: buksan ang live"
        writes("oo bubuksan", "Oo, bubuksan ko ang Loklok")
        listen(afterTheName().also { whispered = it })
        say(whispered, sound(1200, voice = 0.02f) + sound(3000))
        waitFor("the order again") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("buksan ang live"), heard)
        assertTrue(bodies.single(), "bubuksan ko ang Loklok" !in bodies.single())
        // Nothing but answers: then nothing was heard, and nothing is opened.
        heard.clear(); writer = null; says = "Sige, bubuksan ko ang Loklok"
        listen(afterTheName().also { whispered = it })
        say(whispered, sound(1200, voice = 0.02f) + sound(3000))
        waitFor("no order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertTrue(heard.isEmpty())
        assertEquals("I did not hear you.", error)
    }

    @Test fun aWhisperThatMakesNoOrderIsHeardOnceMore() {
        writes("chapter", "chapter book scent")
        says = "HEARD: buksan ang pesbuk"
        listen(Tape().also { whispered = it })
        say(whispered, room(800) + breath(1300) + room(3000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("buksan ang Facebook"), heard)
        assertTrue("whisper" in bodies.single() && "chapter book scent" in bodies.single())
        // When that fails too, the words there are count.
        code = 500; heard.clear(); bodies.clear()
        listen(Tape().also { whispered = it })
        say(whispered, room(800) + breath(1300) + room(3000))
        waitFor("the words") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("chapter book scent"), heard)
    }

    /** The phone's own ear is there, and writes [says] (or what [says] makes of the sound). */
    private fun ownEar(says: (FloatArray) -> String) {
        java.io.File(ctx.noBackupFilesDir, "ear").apply { mkdirs(); resolve("complete").writeText("x") }
        PhoneEar.forgive(); PhoneEar.release()
        PhoneEar.engines = { object : PhoneEar.Engine { override fun write(x: FloatArray) = says(x); override fun release() {} } }
        assertTrue(PhoneEar.usable(ctx))
    }

    /** The phone's quick ear is there, and has written [soFar] of the order once it heard [after] samples. */
    private fun quickEar(after: Int = 8000, soFar: () -> String) {
        java.io.File(ctx.noBackupFilesDir, "ear-quick").apply { mkdirs(); resolve("complete").writeText("x") }
        QuickEar.forgive(); QuickEar.release()
        QuickEar.engines = { object : QuickEar.Engine {
            override fun begin() = object : QuickEar.Line {
                private var n = 0
                override fun hear(x: FloatArray) { n += x.size; fastHeard = maxOf(fastHeard, x.maxOfOrNull { kotlin.math.abs(it) } ?: 0f) }
                override fun end() { fastEnded++ }
                override val words get() = if (n >= after) soFar() else ""
                override fun close() { fastClosed++ }
            }
            override fun release() {}
        } }
        assertTrue(QuickEar.usable(ctx))
    }
    @Volatile private var fastHeard = 0f
    @Volatile private var fastEnded = 0
    @Volatile private var fastClosed = 0

    /** Whispered, and each ear caught half of it: TUC finds the order that sounds like it, and does not ask the AI. */
    @Test fun aWhisperNobodyHeardRightIsKnownByItsSound() {
        writes("matay na", "matay na")
        slow = 6
        ownEar { "matainamaibai" }
        quickEar { "by" }
        listen(Tape().also { whispered = it })
        say(whispered, room(800) + breath(1300) + room(3000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("$error, seen $shown", listOf("patayin ang Wi-Fi"), heard)
        assertTrue(SmartEars.last, "known by its sound" in SmartEars.last)
        assertTrue("$fastHeard", fastHeard > 0.05f) // lifted on its way to the quick ear
        waitFor("the end of its line") { fastEnded == 1 && fastClosed >= 1 }
    }

    /** The words show while they are said, and nobody waits for Gemini when an order is known. */
    @Test fun theQuickEarKnowsAnOrderWhileItIsBeingSaid() {
        slow = 6
        quickEar { "open facebook" }
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(1200, voice = 0.02f))
        waitFor("the order to be seen") { "open Facebook" in shown }
        say(tape, sound(2000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("$error", listOf("open Facebook"), heard)
        assertTrue("$bodies", tape.quietMs <= 700)
        // Words of another kind are not acted on by its word alone: Gemini hears the sound.
        heard.clear(); slow = 0; says = "HEARD: kumusta ang panahon"
        quickEar { "come assistant panel" }
        listen(afterTheName().also { whispered = it }); say(whispered, sound(1200, voice = 0.02f) + sound(3000))
        waitFor("the question") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("$error", listOf("kumusta ang panahon"), heard)
    }

    /** Something faint in the room that no ear makes a word of is not sent to be guessed at. */
    @Test fun aFaintSoundWithoutWordsIsNothing() {
        ownEar { "" }
        quickEar { "" }
        // A short hum, just loud enough to be something and too soft to be surely someone.
        fun faint(ms: Int, loud: Double) = room(1500) + room(ms).mapIndexed { i, r -> (r + sin(2 * PI * 260 * i / 16000) * loud).toInt().toShort() }.toShortArray() + room(6000)
        val sound = listOf(100, 120, 140, 160).asSequence().flatMap { ms -> (4..40).asSequence().map { faint(ms, it * 0.5) } }.first { x -> Tape().also { say(it, x) }.unsure }
        val t = Tape().also { whispered = it }
        listen(t)
        say(t, sound)
        waitFor("the end") { heard.isNotEmpty() || error.isNotEmpty() || again > 0 }
        assertTrue(t.unsure)
        assertTrue("$heard", heard.isEmpty())
        assertTrue("$bodies", bodies.isEmpty())
    }

    /** What took so long: each whisper was thought about twice. Heard the same by both, it is not sent again. */
    @Test fun aWhisperBothEarsHeardTheSameIsDoneAtOnce() {
        writes("kumusta ang", "kumusta ang panahon bukas")
        slow = 4 // the AI hears the sound too, but takes its time
        var loud = 0f
        ownEar { x -> loud = x.maxOf { kotlin.math.abs(it) }; "komusta ang panahon pukas" }
        listen(Tape().also { whispered = it })
        say(whispered, room(800) + breath(1300) + room(3000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("$error, seen $shown", listOf("kumusta ang panahon bukas"), heard)
        assertTrue(SmartEars.last, "agree" in SmartEars.last)
        assertTrue("$loud", loud > 0.05f) // lifted, for the model to hear it
    }

    /** The line wrote no app that is here, the phone's ear one that is: that is a question, not an order. */
    @Test fun twoEarsThatHeardDifferentAppsLeadToAQuestion() {
        writes("buksan ang loy", "buksan ang loy")
        slow = 4
        ownEar { "buksan ang yutub" }
        listen(Tape().also { whispered = it })
        say(whispered, room(800) + breath(1300) + room(3000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        val doubt = com.tuc6.app.chat.Jarvis::class.java.getDeclaredField("doubt").apply { isAccessible = true }.get((ctx as TucApp).jarvis)
        println("heard $heard, seen $shown, doubt $doubt, ${SmartEars.last}")
        assertTrue("$heard", doubt != null)
    }

    @Test fun withoutInternetThePhoneHearsByItself() {
        internet(false)
        assertFalse(SmartEars.usable(ctx))
        ownEar { "buksan ang pesbuk" }
        assertTrue(SmartEars.usable(ctx) && !SmartEars.gemini(ctx))
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(1200, voice = 0.2f) + sound(2000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("$error", listOf("buksan ang Facebook"), heard)
        // Other letters, or an ear that breaks, are no order.
        heard.clear(); ownEar { "\u0431\u0443\u043a\u0441\u0430\u043d" }
        listen(afterTheName().also { whispered = it }); say(whispered, sound(1200, voice = 0.2f) + sound(3000))
        waitFor("nothing") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("I did not hear you.", error)
        error = ""; ownEar { throw IllegalStateException("cannot read the model") }
        listen(afterTheName().also { whispered = it }); say(whispered, sound(1200, voice = 0.2f) + sound(3000))
        waitFor("nothing again") { heard.isNotEmpty() || error.isNotEmpty() || again > 0 } // the phone's recognizer asks once more
        assertEquals("cannot read the model", PhoneEar.trouble)
        assertFalse(PhoneEar.usable(ctx))
    }

    /** Writes [soFar] once it hears something, and [last] when the sound has ended. */
    private fun writes(soFar: String, last: String?) = FakeLive { line, m ->
        when {
            FakeLive.isSetup(m) -> line.ready()
            FakeLive.isSound(m) && line.sounds().size == 1 -> line.content(""""interimInputTranscription":{"text":"$soFar"}""")
            FakeLive.isEnd(m) && last != null -> line.content(""""inputTranscription":{"text":"$last"}""")
        }
    }.also { writer = it }

    /** Says it and is quiet until the order is over; returns how long that quiet was. */
    private fun sayAndStop(tape: Tape, ms: Int = 1200): Int {
        say(tape, sound(ms, voice = 0.2f))
        waitFor("the words so far") { shown.isNotEmpty() }
        var quiet = 0
        while (tape.add(sound(20), 320)) quiet += 20
        return quiet
    }

    @Test fun theWordsAreWrittenWhileTheyAreSaid() {
        val google = writes("Jarvis buksan ang pesbuk", "Jarvis, buksan ang pesbuk.")
        val tape = afterTheName()
        listen(tape)
        val quiet = sayAndStop(tape)
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals("", error)
        assertEquals("buksan ang Facebook", heard.single().trimEnd('.'))
        assertEquals("buksan ang pesbuk", shown.first()) // seen while speaking, without the name
        assertTrue(bodies.isEmpty()) // no recording had to be sent afterwards
        assertTrue("$quiet ms", quiet in 540..700) // a whole order: no long wait
        val line = google.lines.single()
        assertEquals("gemini-3.5-transcribe-live", line.model)
        assertTrue(line.got.first().toString().let { "buksan ang live" in it && "Loklok" !in it })
        assertTrue(SmartEars.last, "Transcribe" in SmartEars.last)
    }

    @Test fun anUnfinishedOrderGetsTime() {
        writes("buksan ang", "buksan ang")
        val tape = afterTheName()
        listen(tape)
        val quiet = sayAndStop(tape)
        assertTrue("$quiet ms", quiet in 1800..2000)
    }

    @Test fun whenTheLastWordIsNotSettledTheWordsSoFarCount() {
        writes("ituro ang YouTube", null)
        val tape = afterTheName()
        listen(tape)
        sayAndStop(tape)
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("ituro ang YouTube"), heard)
        assertTrue(bodies.isEmpty())
    }

    @Test fun aLineThatBreaksLosesNothing() {
        // The first line dies in the middle; the second gets the order from its start.
        val google = FakeLive { line, m ->
            when {
                FakeLive.isSetup(m) -> line.ready()
                FakeLive.isSound(m) && line.number == 0 -> line.ws.close(1011, "Internal error encountered.")
                FakeLive.isEnd(m) -> line.content(""""inputTranscription":{"text":"ituro ang YouTube"}""")
            }
        }.also { writer = it }
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(1200, voice = 0.2f))
        waitFor("the second line") { google.lines.size == 2 && google.lines[1].got.size > 1 }
        say(tape, sound(2000))
        waitFor("the order") { heard.isNotEmpty() || error.isNotEmpty() }
        assertEquals(listOf("ituro ang YouTube"), heard)
        assertTrue(bodies.isEmpty())
    }

    @Test fun silenceIsNotSentToTheLiveLineEither() {
        val google = writes("x", "x")
        val tape = afterTheName()
        listen(tape)
        say(tape, sound(9000))
        waitFor("an end") { error.isNotEmpty() }
        assertTrue(heard.isEmpty() && bodies.isEmpty())
        assertTrue(google.lines.all { it.sounds().isEmpty() })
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

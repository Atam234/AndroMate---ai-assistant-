package com.tuc6.core

import com.tuc6.core.agent.Router
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Finish
import com.tuc6.core.hear.Hearing
import com.tuc6.core.live.EchoGate
import com.tuc6.core.live.HearingHints
import com.tuc6.core.live.LiveLadder
import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveResult
import com.tuc6.core.live.LiveTools
import com.tuc6.core.live.LiveWire
import com.tuc6.core.live.LiveWish
import com.tuc6.core.live.LiveWords
import com.tuc6.core.live.VoiceSense
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.JsonTools
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The live talk and the writing down of speech while it is spoken: what is sent, read and decided. */
class LiveTest {
    private val ids = listOf(
        "gemini-3.1-flash-live-preview", "gemini-3.8-live", "gemini-4-live", "gemini-4-live-translate", "gemini-3.8-live-extended-thinking",
        "gemini-3.5-transcribe-live", "gemini-2.5-flash-native-audio-preview-12-2025",
    )
    private val names = Hearing.Names(apps = listOf("Facebook", "YouTube", "Play Store", "Google"), people = listOf("Mama", "Jun Dela Cruz"))

    @Test fun theNewestTalkingModelIsPicked() {
        val models = ids.map { GeminiModels.Model(it, setOf("bidiGenerateContent")) } + GeminiModels.Model("gemini-5-flash", setOf("generateContent"))
        assertEquals("gemini-4-live", GeminiModels.pickLive(models)) // not the old "flash" one, a translator or a slow thinker
        assertEquals(listOf("gemini-4-live", "gemini-3.8-live"), GeminiModels.talkers("gemini-retired-live", GeminiModels.live(models)).take(2))
        assertEquals("gemini-3.8-live", GeminiModels.talkers("gemini-3.8-live", ids).first()) // the user's own choice, while it exists
        assertEquals(listOf("gemini-4-live", "gemini-3.8-live"), GeminiModels.talkers("", emptyList()))
        assertEquals("gemini-3.5-transcribe-live", GeminiModels.writer(ids))
        assertEquals("gemini-6-transcribe-live", GeminiModels.writer(ids + "gemini-6-transcribe-live"))
        assertEquals(GeminiModels.WRITER, GeminiModels.writer(emptyList()))
    }

    @Test fun aTalkIsSetUpToHearWellAndToLast() {
        fun setup(level: LiveWire.Level, handle: String? = null) = JsonTools.at(
            JsonTools.json.parseToJsonElement(LiveWire.talk("gemini-4-live", "Leda", "Be brief.", LiveTools.screen(), HearingHints(listOf("fil-PH", "en-US"), listOf("Facebook")), level, handle)), "setup",
        )
        val full = setup(LiveWire.Level.FULL, "h1")
        assertEquals("models/gemini-4-live", JsonTools.path(full, "model"))
        assertEquals("AUDIO", JsonTools.path(full, "generationConfig", "responseModalities", 0))
        assertEquals("fil-PH", JsonTools.path(full, "inputAudioTranscription", "languageCodes", 0))
        assertEquals("Facebook", JsonTools.path(full, "inputAudioTranscription", "customVocabulary", 0))
        assertEquals("h1", JsonTools.path(full, "sessionResumption", "handle"))
        assertTrue(JsonTools.at(full, "contextWindowCompression", "slidingWindow") != null)
        assertEquals("550", JsonTools.path(full, "realtimeInputConfig", "automaticActivityDetection", "silenceDurationMs"))
        assertEquals("NON_BLOCKING", JsonTools.path(full, "tools", 0, "functionDeclarations", 0, "behavior")) // it points while it talks
        assertNull(JsonTools.at(full, "generationConfig", "thinkingConfig")) // these models refuse it
        val plain = setup(LiveWire.Level.PLAIN)
        assertNull(JsonTools.at(plain, "sessionResumption")); assertNull(JsonTools.at(plain, "realtimeInputConfig")); assertNull(JsonTools.at(plain, "inputAudioTranscription"))
        assertEquals("point_at", JsonTools.path(plain, "tools", 0, "functionDeclarations", 0, "name"))
        val write = JsonTools.json.parseToJsonElement(LiveWire.write("gemini-3.5-transcribe-live", HearingHints(listOf("fil-PH"), listOf("GCash")), LiveWire.Level.FULL))
        assertEquals("TEXT", JsonTools.path(write, "setup", "generationConfig", "responseModalities", 0))
        assertEquals("GCash", JsonTools.path(write, "setup", "inputAudioTranscription", "customVocabulary", 0))
    }

    @Test fun messagesAreRead() {
        assertTrue(LiveWire.read("""{"setupComplete":{}}""")!!.ready)
        val m = LiveWire.read("""{"serverContent":{"interimInputTranscription":{"text":"ituro ang"},"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"AQID"}}]},"outputTranscription":{"text":"Here"}}}""")!!
        assertEquals("ituro ang", m.interim); assertEquals("Here", m.said); assertEquals(3, m.sound.single().size); assertTrue(m.alive)
        val call = LiveWire.read("""{"toolCall":{"functionCalls":[{"id":"7","name":"point_at","args":{"name":"Wi-Fi"}}]}}""")!!.calls.single()
        assertEquals("Wi-Fi", call.args["name"])
        assertEquals(50_000L, LiveWire.read("""{"goAway":{"timeLeft":"50s"}}""")!!.leavingInMs)
        assertEquals("abc", LiveWire.read("""{"sessionResumptionUpdate":{"newHandle":"abc","resumable":true}}""")!!.handle)
        assertNull(LiveWire.read("""{"sessionResumptionUpdate":{"resumable":false}}""")!!.handle)
        assertEquals("no", LiveWire.read("""{"error":{"message":"no"}}""")!!.error)
        assertNull(LiveWire.read("nonsense"))
        val quiet = LiveWire.answer(call, LiveResult("ok", quiet = true), LiveWire.Level.FULL)
        assertTrue("SILENT" in quiet && "\"id\":\"7\"" in quiet)
        assertFalse("SILENT" in LiveWire.answer(call, LiveResult("ok", quiet = true), LiveWire.Level.SAFE))
        // Little-endian 16-bit sound: 0x0102 goes out as 02 01.
        assertTrue("\"AgE=\"" in LiveWire.sound(shortArrayOf(0x0102)))
    }

    @Test fun wordsSettleAsTheyCome() {
        val w = LiveWords(sentences = true)
        w.open("ituro"); w.open("ituro ang play"); assertEquals("ituro ang play", w.text); assertFalse(w.sure)
        w.settle("Ituro ang Play Store."); assertTrue(w.sure)
        w.open("tapos"); assertEquals("Ituro ang Play Store. tapos", w.text); assertFalse(w.sure)
        val syllables = LiveWords(sentences = false)
        listOf("Blue", "tooth", " is", " here").forEach(syllables::settle)
        assertEquals("Bluetooth is here", syllables.text)
    }

    @Test fun aRefusalAsksForLessThenTurnsToTheNextModel() {
        fun why(code: Int, r: String, ready: Boolean = false) = LiveLadder.why(code, r, ready)
        assertEquals(LiveLadder.Why.REFUSED_SETUP, why(1007, "Request contains an invalid argument."))
        assertEquals(LiveLadder.Why.NO_SUCH_MODEL, why(1008, "models/x is not found for API version v1beta, or is not supported for bidiGenerateContent."))
        assertEquals(LiveLadder.Why.USED_UP, why(1011, "You exceeded your current quota"))
        assertEquals(LiveLadder.Why.BAD_KEY, why(1007, "API key not valid. Please pass a valid API key."))
        assertEquals(LiveLadder.Why.NETWORK, why(0, "timeout")); assertEquals(LiveLadder.Why.NETWORK, why(1011, "Internal error", ready = true))
        val l = LiveLadder(listOf("a", "b"))
        assertTrue(l.next(LiveLadder.Why.REFUSED_SETUP)); assertEquals("a" to LiveWire.Level.SAFE, l.model to l.level)
        assertTrue(l.next(LiveLadder.Why.REFUSED_SETUP)); assertEquals(LiveWire.Level.PLAIN, l.level)
        assertTrue(l.next(LiveLadder.Why.REFUSED_SETUP)); assertEquals("b" to LiveWire.Level.FULL, l.model to l.level)
        assertFalse(l.next(LiveLadder.Why.USED_UP)); assertTrue(l.usedUp)
        val n = LiveLadder(listOf("a"))
        assertEquals(0L, n.waitMs); assertTrue(n.next(LiveLadder.Why.NETWORK)); assertEquals(400L, n.waitMs)
        repeat(5) { assertTrue(n.next(LiveLadder.Why.NETWORK)) }
        assertFalse(n.next(LiveLadder.Why.NETWORK))
        n.works(); assertTrue(n.next(LiveLadder.Why.NETWORK))
    }

    @Test fun tucDoesNotHearItselfButHearsYouOverIt() {
        val g = EchoGate()
        assertTrue(g.passes(-40f, playing = false))
        // Its own voice from the speaker, louder and softer as speech is.
        val own = List(100) { -28f + (it * 7 % 11) - 5 }
        val leaked = own.count { g.passes(it, playing = true) }
        assertEquals(0, leaked)
        // You talk over it, clearly louder than the echo.
        val first = List(20) { -12f }.indexOfFirst { g.passes(it, playing = true) }
        assertTrue(first in 0..5, "let through after ${first * 40} ms")
        assertTrue(g.passes(-24f, playing = true)) // the soft end of your word is not cut
        // With headphones there is no echo, and a normal voice is enough.
        val h = EchoGate(); repeat(20) { h.passes(-62f, playing = true) }
        assertTrue(List(10) { h.passes(-38f, playing = true) }.any { it })
    }

    @Test fun aVoiceIsNoticedAgainstTheRoom() {
        val s = VoiceSense()
        repeat(25) { assertFalse(s.starts(-52f)) }
        assertTrue(List(6) { s.starts(-40f) }.any { it }); assertTrue(s.speaking)
        repeat(20) { s.starts(-52f) }; assertFalse(s.speaking)
    }

    @Test fun onlyWhatYouOrderedIsDone() {
        fun v(t: String) = LiveWish.verdict(t)
        for (t in listOf("buksan ang YouTube", "pwede mo bang buksan ang YouTube", "can you open YouTube for me", "i-on mo ang flashlight", "sige gawin mo", "oo", "tawagan mo si Mama", "yes please"))
            assertEquals(LiveWish.Verdict.DO, v(t), t)
        for (t in listOf("ituro mo ang Wi-Fi", "nasaan ang play store", "paano buksan ang hotspot", "show me the Bluetooth", "what is this")) assertEquals(LiveWish.Verdict.SHOW, v(t), t)
        for (t in listOf("maganda ang kulay nito", "huwag mong buksan ang YouTube", "don't open it", "hello")) assertEquals(LiveWish.Verdict.UNKNOWN, v(t), t)
        assertEquals(LiveWish.Verdict.UNHEARD, v("  "))
        assertEquals(Router.Mode.DO, Router.wants("pakibuksan ang Settings")); assertNull(Router.wants("ayoko buksan"))
    }

    @Test fun aWholeOrderIsDoneSoonAndAnOpenOneMayBreathe() {
        fun ms(t: String) = Finish.quietMs(t, names)
        for (t in listOf("i-on ang flashlight", "Jarvis, buksan ang YouTube", "buksan ang pesbuk", "ituro ang Play Store", "tawagan si Mama", "ituro mo ang wifi")) assertEquals(Finish.DONE_MS, ms(t), t)
        for (t in listOf("buksan ang", "ituro mo", "Jarvis", "Jarvis, buksan", "buksan ang YouTube at", "text Mama na", "", "nasaan ang")) assertEquals(Finish.MORE_MS, ms(t), t)
        // A message or a search can go on; an unknown name may be only half of one.
        for (t in listOf("i-text si Mama na pauwi", "ituro ang Play", "search lofi music", "ano ang kapital ng France")) assertEquals(Finish.LIKELY_MS, ms(t), t)
    }

    @Test fun theWordsSayHowLongAQuietMayLast() {
        fun end(patience: Int?): Int {
            val e = Endpointer(); e.patienceMs = patience
            val step = Endpointer.STEP
            fun sound(ms: Int, voice: Boolean) = ShortArray(ms * 16) { i -> (if (voice) 6000 * kotlin.math.sin(i * 0.07) else ((i * 7919) % 21) - 10.0).toInt().toShort() }
            val all = sound(600, false) + sound(900, true) + sound(3000, false)
            var i = 0
            while (i + step <= all.size) { if (e.add(all.copyOfRange(i, i + step)) == Endpointer.State.DONE) return (i + step) / 16 - 1500; i += step }
            return -1
        }
        assertTrue(end(Finish.DONE_MS) in 580..680, "${end(Finish.DONE_MS)}")
        assertTrue(end(null) in 980..1080); assertTrue(end(Finish.MORE_MS) in 1880..1980)
    }
}

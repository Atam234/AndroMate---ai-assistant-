package com.tuc6.core

import com.tuc6.core.agent.TucBrain
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.NoiseFloor
import com.tuc6.core.hear.Sound
import com.tuc6.core.hear.Tape
import com.tuc6.core.hear.Wav
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HearingTest {
    private val apps = listOf(
        "Facebook", "Messenger", "YouTube", "YT Music", "GCash", "Play Store", "Gmail", "Google", "Chrome", "Shopee", "Lazada", "TikTok", "Spotify", "Instagram",
        "Settings", "Camera", "Clock", "Calculator", "Calendar", "Messages", "Phone", "Contacts", "Gallery", "Maps", "Claude", "ChatGPT", "Gemini", "Wikipedia",
        "ElevenReader", "TUC6.0", "Netflix", "Viber", "WhatsApp", "Telegram", "Canva", "CapCut", "Maya", "Shizuku", "Drive", "Files", "Photos",
    )
    private val people = listOf("Jun Dela Cruz", "Mama", "Maricel", "Kuya Ben", "Tito Boy", "Atty. Reyes")
    private val names = Hearing.Names(apps, people)

    @Test fun namesSpelledByEarBecomeTheApp() {
        val heard = mapOf(
            "buksan ang pesbuk" to "buksan ang Facebook", "buksan mo ang feysbuk" to "buksan mo ang Facebook", "ituro ang plis tor" to "ituro ang Play Store",
            "ituro mo ang pleystor" to "ituro mo ang Play Store", "open yutub" to "open YouTube", "buksan ang mesinjer" to "buksan ang Messenger",
            "buksan ang jikas" to "buksan ang GCash", "nasaan ang syopi" to "nasaan ang Shopee", "buksan ang krom" to "buksan ang Chrome",
            "isara ang ispatipay" to "isara ang Spotify", "buksan ang tik tak" to "buksan ang TikTok", "ituro mo ang seting" to "ituro mo ang Settings",
            "i-open ang lasada" to "i-open ang Lazada", "ituro ang blutut sa screen" to "ituro ang Bluetooth sa screen", "buksan ang waypay" to "buksan ang Wi-Fi",
            "Jarvis, buksan ang insta gram" to "Jarvis, buksan ang Instagram", "buksan ang tsad jipiti" to "buksan ang ChatGPT",
        )
        val wrong = heard.filter { Hearing.repair(it.key, names) != it.value }.map { "${it.key} -> ${Hearing.repair(it.key, names)}" }
        assertEquals(emptyList(), wrong)
    }

    @Test fun peopleAreFoundByTheSoundOfTheirName() {
        assertEquals("tawagan si Maricel", Hearing.repair("tawagan si Marisel", names))
        assertEquals("text Kuya Ben: papunta na ako", Hearing.repair("text koya ben: papunta na ako", names))
        assertEquals("tawagan si Pedro", Hearing.repair("tawagan si Pedro", names)) // nobody of that sound: left alone
    }

    @Test fun ordinaryWordsAreNotTurnedIntoApps() {
        for (t in listOf(
            "buksan ang ilaw", "buksan ang pinto", "ituro mo ang send button", "ituro ang orasan", "nasaan ang tasa", "buksan ang bintana", "ituro mo ito",
            "saan ang banyo", "isara ang gate", "nasaan ang susi ko", "ituro ang presyo", "magkano ang pamasahe", "kumusta ka", "buksan ang kamera", "find the exit",
            "show me the search bar", "nasaan ang likod", "open the door", "ituro ang gitna", "buksan ang YouTube", "nasaan ang aso", "ituro ang mga app",
        )) assertEquals(t, Hearing.repair(t, names), t)
    }

    @Test fun anOrderWordSpelledByEarIsPutRight() {
        assertEquals("buksan ang YouTube", Hearing.repair("boksan ang yutub", names))
        assertEquals("ituro mo ang Gmail", Hearing.repair("etoro mo ang Gmail", names))
        assertEquals("bukas na lang po", Hearing.repair("bukas na lang po", names))
    }

    @Test fun theGuessThatIsAnOrderWins() {
        assertEquals("buksan ang facebook", Hearing.best(listOf("book sun ang face book", "buksan ang facebook", "book Santa Facebook"), names))
        assertEquals("i-on ang flashlight", Hearing.best(listOf("iyon ang flashlight", "i-on ang flashlight"), names))
        assertEquals("ituro ang play store", Hearing.best(listOf("ito ro ang plastor", "ituro ang play store"), names))
        assertEquals("kumusta ka na", Hearing.best(listOf("kumusta ka na", "kamusta kana"), names)) // plain talk: the first guess stays
        assertEquals("", Hearing.best(listOf("", " "), names))
    }

    @Test fun soundNotSpelling() {
        assertTrue(Sound.likeness("pesbuk", "Facebook") > 0.8f)
        assertEquals(1f, Sound.likeness("yutub", "YouTube"))
        val far = Sound.likeness("Facebook", "Messenger")
        assertTrue(far < 0.5f, "$far")
    }

    @Test fun theArrowFindsALabelByItsSound() {
        val brain = TucBrain(LlmClient(ProviderConfig(ProviderKind.GEMINI, "http://x", "k", "gemini-3.8-flash"), HttpTransport { _, _, _ -> error("no AI needed") }))
        val frame = Frame(FrameSource.SCREEN, 1080, 2400, null, listOf("Facebook", "Messenger", "Camera", "Delete all").mapIndexed { i, t ->
            UiElement(i + 1, t, "TextView", Rect(i * 200f, 100f, 150f, 150f), clickable = true)
        })
        assertEquals("Messenger", brain.quickPoint("ituro mo ang mesindyer", frame)?.marks?.single()?.label)
        assertNull(brain.quickPoint("ituro mo ang dilit ol", frame)) // nothing that deletes is pointed at on a guess
    }

    // ---- where an order starts and ends -------------------------------------------------------------

    private val rnd = Random(7)
    /** [ms] of room noise at [noise], with a voice-like tone of [voice] on top. */
    private fun sound(ms: Int, noise: Float = 0.002f, voice: Float = 0f) = ShortArray(ms * 16) { i ->
        val v = if (voice == 0f) 0.0 else voice * (0.6 * sin(2 * PI * 180 * i / 16000) + 0.4 * sin(2 * PI * 900 * i / 16000)) * (0.7 + 0.3 * sin(2 * PI * 4 * i / 16000))
        ((v + noise * rnd.nextGaussian()) * 32767).toInt().coerceIn(-32768, 32767).toShort()
    }

    private fun run(e: Endpointer, vararg parts: ShortArray): Pair<Endpointer.State, Int> {
        val all = parts.reduce { a, b -> a + b }
        var i = 0
        while (i < all.size) { val n = minOf(640, all.size - i); if (e.add(all.copyOfRange(i, i + n)).let { it == Endpointer.State.DONE || it == Endpointer.State.NOTHING }) return e.state to (i + n) / 16; i += n }
        return e.state to all.size / 16
    }

    @Test fun aPauseToBreatheDoesNotEndTheOrder() {
        val e = Endpointer()
        val (state, at) = run(e, sound(800), sound(900, voice = 0.2f), sound(700), sound(900, voice = 0.2f), sound(3000))
        assertEquals(Endpointer.State.DONE, state)
        assertTrue(at in 4200..4500, "$at") // 3300 ms of talk and pauses, then one second of quiet
        val span = e.span(at * 16)
        assertTrue(span.first / 16 in 300..700 && span.last / 16 in 3400..3750, "${span.first / 16}..${span.last / 16}")
    }

    @Test fun aQuietVoiceIsHeardAndACoughOrSilenceIsNot() {
        assertEquals(Endpointer.State.DONE, run(Endpointer(), sound(600, noise = 0.0006f), sound(900, noise = 0.0006f, voice = 0.01f), sound(2500, noise = 0.0006f)).first)
        assertEquals(Endpointer.State.NOTHING, run(Endpointer(), sound(1000), sound(60, voice = 0.4f), sound(6000)).first)
        assertEquals(Endpointer.State.NOTHING, run(Endpointer(), sound(7000)).first)
    }

    @Test fun talkingRightAwayAndInANoisyRoomWorks() {
        val known = NoiseFloor().also { it.add(-54f, 20) } // the name ear knew how loud the room is
        assertEquals(Endpointer.State.DONE, run(Endpointer(known), sound(1200, voice = 0.2f), sound(2500)).first)
        val (state, at) = run(Endpointer(), sound(1000, noise = 0.03f), sound(1500, noise = 0.03f, voice = 0.35f), sound(3000, noise = 0.03f))
        assertEquals(Endpointer.State.DONE, state)
        assertTrue(at in 3300..3700, "$at")
    }

    @Test fun itsOwnChimeIsNotAVoice() {
        val e = Endpointer().apply { ignore(400) }
        assertEquals(Endpointer.State.NOTHING, run(e, sound(300, voice = 0.4f), sound(7000)).first)
    }

    @Test fun anOrderInTheSameBreathAsTheNameIsKeptWhole() {
        val name = sound(500, voice = 0.2f)
        val tape = Tape(NoiseFloor().also { it.add(-54f, 20) }, head = name)
        val order = sound(1300, voice = 0.2f) + sound(2000)
        var i = 0
        while (i < order.size && tape.add(order.copyOfRange(i, minOf(i + 1600, order.size)), minOf(1600, order.size - i))) { i += 1600; if (i == 3200) assertTrue(tape.speaking) }
        var got: ShortArray? = null
        tape.whenOver { got = it }
        val ms = got!!.size / 16
        assertTrue(ms in 1950..2250, "$ms") // the end of the name, the order, and a little quiet: nothing cut off the front
        assertEquals(name[100], got!![100])
    }

    @Test fun theNameAloneWaitsForTheOrder() {
        val tape = Tape(NoiseFloor().also { it.add(-54f, 20) }, head = sound(500, voice = 0.2f))
        val order = sound(400) + sound(150, voice = 0.4f) /* the chime */ + sound(2500) + sound(1000, voice = 0.2f) + sound(1500)
        var i = 0; var going = true
        while (going && i < order.size) {
            if (i == 6400) { assertTrue(!tape.speaking); tape.ignore(350) }
            going = tape.add(order.copyOfRange(i, minOf(i + 1600, order.size)), minOf(1600, order.size - i)); i += 1600
        }
        var got: ShortArray? = null
        tape.whenOver { got = it }
        assertTrue(got!!.size / 16 in 1300..1900, "${got!!.size / 16}")
        val quiet = Tape(head = sound(500, voice = 0.2f)); var end: Any? = "?"
        while (quiet.add(sound(100), 1600)) Unit
        quiet.whenOver { end = it }
        assertNull(end)
    }

    @Test fun aSilentMicrophoneAtTheStartDoesNotMakeTheRoomSoundLikeAVoice() {
        assertEquals(Endpointer.State.NOTHING, run(Endpointer(), ShortArray(400 * 16), sound(7000)).first)
    }

    @Test fun theOrderGoesToGeminiAsSoundWithTheAppNames() {
        var body = ""
        val http = HttpTransport { _, _, b -> body = b; """{"candidates":[{"content":{"parts":[{"text":"\"buksan ang Facebook\"\n"}]}}]}""" }
        val brain = TucBrain(LlmClient(ProviderConfig(ProviderKind.GEMINI, "http://x", "k", "gemini-3.5-flash-lite"), http))
        val wav = Wav.of(sound(500, voice = 0.02f))
        assertEquals("RIFF", String(wav, 0, 4)); assertEquals(44 + 500 * 32, wav.size)
        assertTrue((44 until wav.size step 2).maxOf { kotlin.math.abs((wav[it].toInt() and 0xFF) or (wav[it + 1].toInt() shl 8)) } > 6000) // a quiet voice is lifted
        assertEquals("buksan ang Facebook", brain.hear(wav, apps))
        assertTrue("audio/wav" in body && "GCash" in body && "minimal" in body)
        val silent = TucBrain(LlmClient(ProviderConfig(ProviderKind.GEMINI, "http://x", "k", "m"), { _, _, _ -> """{"candidates":[{"content":{"parts":[{"text":"(nothing)"}]}}]}""" }))
        assertEquals("", silent.hear(wav, apps))
    }
}

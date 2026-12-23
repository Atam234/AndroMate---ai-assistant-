package com.tuc6.core

import com.tuc6.core.agent.Router
import com.tuc6.core.grounding.Prompts
import com.tuc6.core.hear.Biquad
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Sound
import com.tuc6.core.hear.Tape
import com.tuc6.core.hear.Whisper
import com.tuc6.core.wake.Agc
import com.tuc6.core.wake.SecondLook
import com.tuc6.core.wake.WakeWords
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whispers: as soft as a phone really hears them (an RMS near -62 dB, a few dozen steps of 16-bit sound). */
class WhisperTest {
    private val rnd = Random(3)
    private val names = Hearing.Names(apps = listOf("Facebook", "YouTube", "Google", "GCash", "Play Store", "Camera"), people = listOf("Mama", "Dave"))

    /** [ms] of a quiet room, with syllables of breath ([breath]) or of a voice at 140 Hz ([voice]) in it. */
    private fun sound(ms: Int, breath: Float = 0f, voice: Float = 0f): ShortArray {
        val band = Biquad.highPass(700f); val rumble = Biquad.lowPass(120f)
        return ShortArray(ms * 16) { i ->
            val t = i / 16000.0
            val syllable = (0.55 + 0.45 * sin(2 * PI * 4 * t)).toFloat()
            val air = band.next(rnd.nextGaussian().toFloat()) * breath * syllable
            val tone = (1..12).sumOf { h -> sin(2 * PI * 140 * h * t) / h }.toFloat() * voice * syllable
            val room = rumble.next(rnd.nextGaussian().toFloat()) * 0.006f + rnd.nextGaussian().toFloat() * 0.00008f
            ((air + tone + room) * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun tape(vararg parts: ShortArray): Pair<Tape, ShortArray?> {
        val t = Tape(); val all = parts.reduce { a, b -> a + b }; var i = 0
        while (i < all.size) { val n = minOf(640, all.size - i); if (!t.add(all.copyOfRange(i, i + n), n)) break; i += n }
        var got: ShortArray? = null
        t.whenOver { got = it }
        return t to got
    }

    @Test fun aWhisperIsRecordedWholeAndKnownForWhatItIs() {
        val (t, order) = tape(sound(1000), sound(1500, breath = 0.0008f), sound(2500))
        assertNotNull(order)
        assertTrue(order.size / 16 in 1700..2600, "${order.size / 16}")
        assertTrue(t.whisper)
    }

    @Test fun aSoftVoiceIsNoWhisperAndSilenceIsNoOrder() {
        val (t, order) = tape(sound(1000), sound(1500, voice = 0.0015f), sound(2500))
        assertNotNull(order); assertFalse(t.whisper)
        assertNull(tape(sound(7000)).second)
    }

    /** "Nakakatakot": Jarvis whispered back to whoever whispered. He is to hear a whisper, never to answer in one. */
    @Test fun jarvisNeverWhispersBack() {
        for (screen in listOf(true, false)) com.tuc6.core.live.LiveTools.system(canDo = screen, "Tagalog").let {
            assertTrue("Never whisper yourself" in it && "normal, clear, full voice" in it)
            assertTrue("hushed" !in it && "soft voice" !in it)
        }
    }

    private class Heard(val takes: List<SecondLook.Take>, val look: SecondLook)
    private fun look(all: ShortArray): Heard {
        val look = SecondLook(); val agc = Agc(); val takes = mutableListOf<SecondLook.Take>(); var i = 0
        while (i + 1600 <= all.size) {
            val pcm = all.copyOfRange(i, i + 1600); val x = FloatArray(1600) { pcm[it] / 32768f }
            agc.process(x); look.add(pcm, x, 1600)?.let { takes += it }; i += 1600
        }
        return Heard(takes, look)
    }

    @Test fun whoeverStartsToSpeakIsListenedToFromTheStart() {
        val h = look(sound(3050) + sound(800, breath = 0.0008f) + sound(200))
        val take = h.takes.single()
        assertTrue(take.whisper && h.look.whispering() && h.look.open)
        assertTrue(take.sound.size / 16 in 950..1150, "${take.sound.size / 16}") // 0.6 s before it, and what was said since
        assertTrue(take.sound.maxOrNull()!! > 0.15f, "a whisper is lifted: ${take.sound.maxOrNull()}")
        assertEquals(false, h.look.asVoice().whisper)
        assertTrue(h.look.asVoice().sound.size > take.sound.size) // from the same start, up to now
        val v = look(sound(2000) + sound(800, voice = 0.002f))
        assertFalse(v.takes.single().whisper)
        assertTrue(look(sound(8000)).takes.isEmpty())
        // The same voice going on is not looked at again; a new one after a calm moment is.
        assertEquals(1, look(sound(1000) + sound(4000, voice = 0.002f)).takes.size)
        assertEquals(2, look(sound(1000) + sound(900, voice = 0.002f) + sound(1200) + sound(900, breath = 0.0008f)).takes.size)
        val gone = look(sound(1000) + sound(700, voice = 0.002f) + sound(2600))
        assertFalse(gone.look.open)
    }

    @Test fun whisperedNamesAreSpelledWithoutAVoice() {
        val assets = File("../app/src/main/assets/kws")
        val vocab = WakeWords.parseVocab(File(assets, "vocab.txt").readText())
        val tokens = File(assets, "tokens.txt").readLines().map { it.substringBeforeLast(' ') }.toSet()
        for (name in listOf("Jarvis", "Friday", "Vivian", "Edith", "Boss")) {
            val lines = WakeWords.whispered(name, vocab)
            assertTrue(lines.isNotEmpty(), name)
            for (l in lines) {
                assertTrue(l.endsWith(" @${WakeWords.WHISPER}"), l)
                l.substringBefore(" @").split(' ').forEach { assertTrue(it in tokens, "$it in $l") }
            }
            assertTrue(lines.none { it.substringBefore(" @") in WakeWords.lines(name, vocab).map { l -> l.substringBefore(" @") } })
        }
        assertTrue(WakeWords.lines("Whisper", vocab).none { it.endsWith("@${WakeWords.WHISPER}") }) // even for that name
    }

    @Test fun whisperedWordsFindTheirNames() {
        val w = Sound.How.WHISPER
        assertEquals("buksan ang Google", Hearing.repair("puksan ang kukel", names, w))
        assertEquals("tawagan si Dave", Hearing.repair("tawagan si Tayb", names, w))
        assertTrue(Sound.likeness("chikas", "GCash", w) > Sound.likeness("chikas", "GCash"))
        assertEquals("buksan ang YouTube", Hearing.repair("buksan ang YouTube", names, w))
        assertFalse(Hearing.doubtful("puksan ang pesbuk", names))
        assertFalse(Hearing.doubtful("i-on ang flashlight", names))
        assertFalse(Hearing.doubtful("ano ang kapital ng France", names))
        assertTrue(Hearing.doubtful("chapter book scent", names))
        assertTrue(Hearing.doubtful("", names))
        assertTrue("whispers" in Prompts.hear(w) && "whispers" !in Prompts.hear())
        assertEquals(Router.Mode.DO, Router.wants(Hearing.repair("puksan ang kukel", names, w)))
    }

    @Test fun orderWordsAreExpected() = assertTrue(Hearing.WORDS.size <= 24 && "buksan" in Hearing.WORDS && "pataas" in Hearing.WORDS)
}

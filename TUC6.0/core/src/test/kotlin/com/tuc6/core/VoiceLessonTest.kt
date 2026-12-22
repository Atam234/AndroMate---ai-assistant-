package com.tuc6.core

import com.tuc6.core.wake.VoiceLesson
import com.tuc6.core.wake.WakeWords
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceLessonTest {
    private val vocab = setOf("▁JA", "R", "VI", "S", "▁JO", "B", "▁IS", "▁BE", "ES", "D", "▁JU", "GE", "▁DA", "▁DO", "▁YOU", "▁CHA", "IES", "'", "B", "I", "E", "CE", "▁THE")
    private fun w(s: String) = s.split(' ')

    @Test fun theSpellingsItKeepsComingBackToAreKept() {
        // The model writes the first piece of a word with a space in front.
        val written = List(5) { listOf(" JA", "B", "I", "E", "CE") } + List(3) { listOf(" JU", "D", "GE", " BE", "ES") } + listOf(listOf(" JA", "B", "IES"))
        val got = VoiceLesson.pick(written, "Jarvis", whispered = false, vocab = vocab, built = emptyList())
        assertEquals("▁JA B I E CE", got.first())
        assertTrue("▁JA B IES" !in got) // only once: chance
    }

    @Test fun ordinaryWordsNeverWakeIt() {
        val written = List(9) { w("▁DA VI S") } + List(9) { w("▁JO B ▁IS") } + List(9) { w("▁DO ▁YOU") } + List(9) { w("▁THE") }
        assertEquals(emptyList(), VoiceLesson.pick(written, "Jarvis", false, vocab, emptyList()))
        // Whispered, they only count while someone whispers. "Do you" sounds like nothing of it either way.
        val soft = VoiceLesson.pick(written, "Jarvis", true, vocab, emptyList())
        assertTrue("▁JO B ▁IS" in soft && "▁DO ▁YOU" !in soft)
    }

    @Test fun theFileHasTheSameSpellings() {
        val file = java.io.File("../app/src/main/assets/kws/keywords.txt").readLines().filter { it.isNotBlank() }
        assertEquals(WakeWords.JARVIS.map { "$it @JARVIS" }, file)
        val pieces = java.io.File("../app/src/main/assets/kws/tokens.txt").readLines().map { it.substringBeforeLast(' ') }.toSet()
        for (l in WakeWords.JARVIS + WakeWords.STOP_LINE.substringBefore(" @")) assertTrue(l.split(' ').all { it in pieces }, l)
    }

    @Test fun aPhoneFullOfAppsNeverPushesOutTheOrderWords() {
        val v = com.tuc6.core.hear.Hearing.vocabulary(List(200) { "App $it" })
        assertEquals(100, v.size)
        assertTrue(v.containsAll(com.tuc6.core.hear.Hearing.WORDS + com.tuc6.core.hear.Hearing.SETTINGS))
        assertTrue("App 0" in v)
    }

    @Test fun whatItKnewAlreadyIsNotLearnedAgain() {
        val built = WakeWords.JARVIS
        assertEquals(emptyList(), VoiceLesson.pick(List(30) { w("▁JA R VI S") }, "Jarvis", false, vocab, built))
    }

    @Test fun aPieceTheModelDoesNotHaveIsNeverPassedOn() {
        // One of those ends the whole process deep inside the native code.
        assertEquals(emptyList(), VoiceLesson.pick(List(30) { w("▁JA BA S") }, "Jarvis", false, vocab, emptyList()))
    }

    @Test fun eachTakeIsHeardInManyWays() {
        val take = ShortArray(16000) { (3000 * sin(2 * PI * 200 * it / 16000)).toInt().toShort() }
        val v = VoiceLesson.versions(take)
        assertEquals(10, v.size)
        assertTrue(v.map { it.size }.distinct().size >= 5)
        assertTrue(v.all { x -> x.all { abs(it) <= 1f } })
        assertTrue(v.zip(VoiceLesson.versions(take)).all { (a, b) -> a.contentEquals(b) }) // the same lesson gives the same result
    }
}

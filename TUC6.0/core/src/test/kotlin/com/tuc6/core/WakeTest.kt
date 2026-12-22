package com.tuc6.core

import com.tuc6.core.wake.Agc
import com.tuc6.core.wake.WakeSensitivity
import com.tuc6.core.wake.WakeWords
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WakeTest {
    private val assets = File("../app/src/main/assets/kws")
    private val vocab by lazy { WakeWords.parseVocab(File(assets, "vocab.txt").readText()) }

    @Test fun piecesMatchSentencePiece() {
        // Expected values from sentencepiece itself on the model's bpe.model.
        val expected = mapOf(
            "JARVIS" to "▁JA R VI S", "Hey Jarvis" to "▁HE Y ▁JA R VI S", "jarvis please" to "▁JA R VI S ▁P LE AS E",
            "TUC" to "▁T U C", "Friday" to "▁F RI DAY", "Kaibigan" to "▁K A I B IG AN", "Alexa" to "▁A LE X A",
            "Maria" to "▁MAR IA", "computer" to "▁COMP U TER", "Jarbis" to "▁JA R B IS", "Edith" to "▁E DI TH",
        )
        for ((name, pieces) in expected) assertEquals(pieces, WakeWords.segment(WakeWords.normalize(name), vocab), name)
    }

    @Test fun jarvisUsesTheTunedLinesAndOthersGetFilipinoVariants() {
        assertEquals(WakeWords.JARVIS.map { "$it @JARVIS" }, WakeWords.lines(" jarvis! ", vocab))
        assertEquals(File(assets, "keywords.txt").readLines().filter { it.isNotBlank() }, WakeWords.lines("Jarvis", vocab))
        assertEquals(listOf("▁F RI DAY @FRIDAY", "▁P RI DAY @FRIDAY"), WakeWords.lines("Friday", vocab))
        assertEquals(listOf("▁K AR VI S @KARVIS", "▁K AR B IS @KARVIS"), WakeWords.lines("Karvis", vocab))
        assertEquals(listOf("▁HE Y ▁T U C @HEY_TUC"), WakeWords.lines("hey, TUC", vocab))
        assertTrue(WakeWords.lines("  ", vocab).isEmpty())
        assertTrue(WakeWords.lines("ジャービス", vocab).isEmpty())
    }

    @Test fun everyPieceIsOneTheModelKnows() {
        // An unknown piece would make the native spotter refuse the stream.
        val tokens = File(assets, "tokens.txt").readLines().map { it.substringBefore(' ') }.toSet()
        for (name in listOf("Jarvis", "Friday", "Hey TUC", "Kaibigan", "Edith", "Vivian")) {
            for (line in WakeWords.lines(name, vocab)) {
                line.substringBefore(" @").split(' ').forEach { assertTrue(it in tokens, "$it in $line") }
            }
        }
    }

    @Test fun agcMatchesTheEvaluationScript() {
        // Same signal and expected values as the Python AGC that picked the settings.
        val x = FloatArray(3200) { i -> ((if (i < 1600) 0.01 else 0.4) * sin(i * 0.05)).toFloat() }
        val agc = Agc(maxGain = 12f, floor = 0.0015f)
        agc.process(x)
        val expected = mapOf(100 to -0.014863326, 1000 to -0.011330106, 1599 to -0.053442139, 1700 to -0.070430249, 3199 to 0.107164867)
        for ((i, v) in expected) assertTrue(abs(x[i] - v) < 2e-4, "sample $i: ${x[i]} vs $v")
        assertEquals(1f, agc.gain)
    }

    @Test fun agcLiftsAQuietVoiceButNeverClipsOrBoostsALoudOne() {
        val agc = Agc()
        val quiet = FloatArray(32000) { i -> (0.02 * sin(i * 0.3)).toFloat() } // 2 s of a soft voice
        agc.process(quiet)
        val tail = quiet.copyOfRange(30000, 32000).maxOf { abs(it) }
        assertTrue(tail > 0.2f && tail <= 0.36f, "soft voice lifted to $tail")
        val loud = FloatArray(1600) { i -> (0.9 * sin(i * 0.3)).toFloat() }
        val original = loud.copyOf()
        agc.process(loud)
        assertTrue(loud.indices.all { abs(loud[it] - original[it]) < 1e-6 }, "a loud word is left as it is")
        val silence = FloatArray(16000)
        agc.process(silence)
        assertTrue(silence.all { it == 0f })
    }

    @Test fun sensitivityDefaultsToHearingMore() {
        assertEquals(WakeSensitivity.HIGH, WakeSensitivity.parse(null))
        assertEquals(WakeSensitivity.LOW, WakeSensitivity.parse("LOW"))
        assertTrue(WakeSensitivity.HIGH.threshold < WakeSensitivity.MEDIUM.threshold)
        assertTrue(WakeSensitivity.MEDIUM.threshold < WakeSensitivity.LOW.threshold)
    }
}

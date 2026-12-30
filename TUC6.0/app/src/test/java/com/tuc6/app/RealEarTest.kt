package com.tuc6.app

import com.tuc6.app.voice.PhoneEar
import com.tuc6.app.voice.QuickEar
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The real recognizer behind [PhoneEar], on a computer: only with EAR_DIR (its unpacked files), EAR_WAVS (16 kHz mono
 * recordings, each with its words in a .txt beside it) and LD_LIBRARY_PATH (sherpa-onnx's desktop JNI library, v2.0.4).
 */
class RealEarTest {
    @Test fun itWritesDownWhatIsSaid() {
        val dir = System.getenv("EAR_DIR"); assumeTrue(dir != null)
        val began = System.nanoTime()
        val ear = PhoneEar.Omnilingual(File(dir, "model.int8.onnx"), File(dir, "tokens.txt"))
        println("ear loaded in ${(System.nanoTime() - began) / 1_000_000} ms")
        for (f in File(System.getenv("EAR_WAVS")).listFiles()!!.filter { it.extension == "wav" }.sorted()) {
            val b = f.readBytes(); val pcm = ShortArray((b.size - 44) / 2) { ((b[44 + 2 * it].toInt() and 0xff) or (b[45 + 2 * it].toInt() shl 8)).toShort() }
            val t = System.nanoTime()
            val said = PhoneEar.tidy(ear.write(PhoneEar.ready(pcm, roomDb = -75f)))
            println("ear ${pcm.size / 16} ms of sound in ${(System.nanoTime() - t) / 1_000_000} ms: $said | ${File(f.path.removeSuffix("wav") + "txt").readText()}")
            assertTrue(f.name, said.isNotBlank())
        }
        ear.release()
    }

    /** The quick ear, fed the way the phone feeds it: only with QUICK_DIR (its unpacked files) and the same EAR_WAVS. */
    @Test fun theQuickOneHasTheWordsWhileTheyAreSaid() {
        val dir = System.getenv("QUICK_DIR"); assumeTrue(dir != null)
        val began = System.nanoTime()
        val ear = QuickEar.FastConformer("$dir/encoder.int8.onnx", "$dir/decoder.int8.onnx", "$dir/joiner.int8.onnx", "$dir/tokens.txt")
        println("quick ear loaded in ${(System.nanoTime() - began) / 1_000_000} ms")
        for (f in File(System.getenv("EAR_WAVS")).listFiles()!!.filter { it.extension == "wav" }.sorted()) {
            val b = f.readBytes(); val pcm = ShortArray((b.size - 44) / 2) { ((b[44 + 2 * it].toInt() and 0xff) or (b[45 + 2 * it].toInt() shl 8)).toShort() }
            val lift = com.tuc6.core.hear.Lift(com.tuc6.core.hear.Lift.mostIn(-75f)); val line = ear.begin(); var worst = 0L; var all = 0L; var first = -1
            fun timed(work: () -> Unit) { val t = System.nanoTime(); work(); val ms = (System.nanoTime() - t) / 1_000_000; all += ms; worst = maxOf(worst, ms) }
            for (i in pcm.indices step 1280) {
                val x = pcm.copyOfRange(i, minOf(i + 1280, pcm.size)).also { lift.process(it) }
                timed { line.hear(FloatArray(x.size) { x[it] / 32768f }) }
                if (first < 0 && line.words.isNotBlank()) first = (i + 1280) / 16
            }
            timed { line.hear(FloatArray(11200)); line.end() }
            println("quick ${pcm.size / 16} ms of sound in $all ms (one step at most $worst), first word after $first ms: ${line.words} | ${File(f.path.removeSuffix("wav") + "txt").readText()}")
            line.close()
        }
        ear.release()
    }
}

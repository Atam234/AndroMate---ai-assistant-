package com.tuc6.core

import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.SpeechBand
import com.tuc6.core.hear.Whisper
import com.tuc6.core.live.VoiceSense
import com.tuc6.core.wake.Agc
import com.tuc6.core.wake.SecondLook
import com.tuc6.core.wake.WakeWords
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test

/**
 * Not a check of the build: runs the app's own hearing over recorded scenes, for docs/wake-eval.md.
 * WHISPER_SCENES names a folder made by tools/kws-eval/scenes.py; without it this does nothing.
 */
class WhisperScenes {
    private val dir = System.getenv("WHISPER_SCENES")?.let(::File)
    private class Scene(val name: String, val from: Int, val to: Int, val pcm: ShortArray)

    private fun scenes(list: String): Sequence<Scene> = File(dir, list).takeIf { dir != null && it.exists() }?.readLines().orEmpty().asSequence().map { line ->
        val (name, a, b) = line.split('\t')
        val bytes = File(dir, "$name.raw").readBytes()
        val pcm = ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        Scene(name, (a.toFloat() * 1000).toInt(), (b.toFloat() * 1000).toInt(), pcm)
    }

    /** Orders: is all of it recorded, and is a whisper known for one? */
    @Test fun orders() {
        class Sum { var n = 0; var started = 0; var whole = 0; var early = 0; var late = 0; var whisper = 0; var live = 0 }
        val sums = LinkedHashMap<String, Sum>()
        for (scene in scenes("orders.tsv")) {
            val s = sums.getOrPut(scene.name.substringBeforeLast('_')) { Sum() }
            val e = Endpointer()
            var i = 0
            while (i + 640 <= scene.pcm.size && e.state != Endpointer.State.DONE) { e.add(scene.pcm, i, i + 640); i += 640 }
            val began = e.state == Endpointer.State.SPEAKING || e.state == Endpointer.State.DONE
            val early = e.state == Endpointer.State.DONE && i / 16 < scene.to + 300
            val late = began && e.from / 16 > scene.from + 150
            val sense = VoiceSense(); val band = SpeechBand()
            if ((0..scene.pcm.size - 640 step 640).any { sense.starts(band.loudness(scene.pcm, it, it + 640)) }) s.live++
            s.n++
            if (began) s.started++
            if (early) s.early++
            if (late) s.late++
            if (began && !early && !late) s.whole++
            if (Whisper.isIn(scene.pcm, scene.from * 16, maxOf(scene.to, scene.from + 500) * 16)) s.whisper++
        }
        if (sums.isNotEmpty()) File(dir, "orders.txt").writeText(sums.entries.joinToString("\n") { (k, s) ->
            "%-16s of %d: started %d, whole %d (cut short %d, began late %d), called a whisper %d, Live notices %d".format(k, s.n, s.started, s.whole, s.early, s.late, s.whisper, s.live)
        })
    }

    /** The name: what the wake ear hands to the spotter, piece by piece, for ear.py to run the real spotter on. */
    @Test fun looks() {
        val vocab = File("../app/src/main/assets/kws/vocab.txt").takeIf { dir != null }?.readText() ?: return
        File(dir, "whispered.txt").writeText(WakeWords.whispered("Jarvis", WakeWords.parseVocab(vocab)).joinToString("\n"))
        for (scene in scenes("names.tsv")) {
            val look = SecondLook(); val agc = Agc()
            val lifted = ByteBuffer.allocate(scene.pcm.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            val log = StringBuilder()
            var i = 0
            while (i + 1600 <= scene.pcm.size) {
                val pcm = scene.pcm.copyOfRange(i, i + 1600)
                val x = FloatArray(1600) { pcm[it] / 32768f }
                agc.process(x)
                val take = look.add(pcm, x, 1600)
                i += 1600
                x.forEach(lifted::putFloat)
                // For each piece: length of a new take (0: none), was it a whisper, is the second stream open, is the last second a whisper, length of the take as a voice.
                log.append(take?.sound?.size ?: 0).append(' ').append(if (take?.whisper == true) 1 else 0).append(' ').append(if (look.open) 1 else 0)
                    .append(' ').append(if (look.whispering()) 1 else 0).append(' ').append(look.asVoice().sound.size).append('\n')
            }
            File(dir, "${scene.name}.f32").writeBytes(lifted.array().copyOf(i * 4))
            File(dir, "${scene.name}.log").writeText(log.toString())
        }
    }
}

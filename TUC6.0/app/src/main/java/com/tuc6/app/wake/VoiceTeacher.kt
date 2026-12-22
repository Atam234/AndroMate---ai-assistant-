package com.tuc6.app.wake

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tuc6.app.tuc
import com.tuc6.app.voice.Microphone
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Tape
import com.tuc6.core.wake.VoiceLesson
import com.tuc6.core.wake.WakeWords

/**
 * "Teach Jarvis your voice": the user says the name a few times aloud and a few times whispered, and
 * TUC's own ear learns how that sounds ([VoiceLesson]). The recordings stay in memory only until it
 * is over; what is kept is how the name is spelled. Nothing leaves the phone. Main thread only.
 */
class VoiceTeacher(private val ctx: Context, private val tell: (Step) -> Unit) {
    sealed class Step {
        /** Say it now: take [n] of [of]. */
        data class Say(val n: Int, val of: Int, val whisper: Boolean, val note: String = "") : Step()
        data object Learning : Step()
        /** [spellings]: how many new ones it listens for now; 0 when it knew this voice well already. */
        data class Done(val spellings: Int) : Step()
        data class Failed(val why: String) : Step()
    }

    private val main = Handler(Looper.getMainLooper())
    private val chime = Chime()
    private var tape: Tape? = null
    private var run = 0
    val running: Boolean get() = active
    private var active = false

    fun start() {
        cancel()
        active = true
        ctx.tuc.jarvis.holdEar()
        take(++run, emptyList(), emptyList(), "")
    }

    /** Ends without learning anything. */
    fun cancel() { if (!active) return; active = false; run++; tape?.close(); tape = null; ctx.tuc.jarvis.freeEar() }

    private fun take(mine: Int, spoken: List<ShortArray>, whispered: List<ShortArray>, note: String) {
        if (mine != run) return
        val n = spoken.size + whispered.size
        val whispers = if (ctx.tuc.settings.hearWhispers) VoiceLesson.TAKES else 0
        if (n == VoiceLesson.TAKES + whispers) { learn(mine, spoken, whispered); return }
        val whisper = n >= VoiceLesson.TAKES
        tell(Step.Say(n + 1, VoiceLesson.TAKES + whispers, whisper, note))
        val t = Tape(whispered = whisper).also { tape = it }
        t.whenOver { order -> main.post {
            if (mine != run) return@post
            tape = null
            val sound = order?.takeIf { it.size > Endpointer.RATE / 4 }
            when {
                sound == null -> take(mine, spoken, whispered, "I did not hear you. A little closer, please.")
                sound.size > Endpointer.RATE * 5 / 2 -> take(mine, spoken, whispered, "Only the name, please.")
                whisper && !t.whisper -> take(mine, spoken, whispered, "That was not a whisper. Breathe it, with no voice.")
                !whisper && t.whisper -> take(mine, spoken, whispered, "That was a whisper. First in your normal voice.")
                whisper -> take(mine, spoken, whispered + sound, "")
                else -> take(mine, spoken + sound, whispered, "")
            }
        } }
        main.postDelayed({
            if (mine == run) Microphone.record(ctx, t, onOpen = { main.post { if (mine == run) { t.ignore(CHIME_MS); chime.play(if (whisper) 0.35f else 1f) } } }, onFail = { why -> main.post { if (mine == run) fail(why) } })
        }, BETWEEN_MS)
    }

    private fun fail(why: String) { active = false; run++; tape?.close(); tape = null; ctx.tuc.jarvis.freeEar(); tell(Step.Failed(why)) }

    private fun learn(mine: Int, spoken: List<ShortArray>, whispered: List<ShortArray>) {
        tell(Step.Learning)
        val name = ctx.tuc.settings.wakeName
        Thread({
            val got = runCatching {
                val vocab = WakeWords.parseVocab(ctx.assets.open("kws/vocab.txt").bufferedReader().use { it.readText() })
                val r = recognizer()
                try {
                    val built = WakeWords.lines(name, vocab).map { it.substringBefore(" @") }
                    val faint = WakeWords.whispered(name, vocab).map { it.substringBefore(" @") }
                    VoiceLesson.pick(write(r, spoken), name, false, vocab.keys, built) to VoiceLesson.pick(write(r, whispered), name, true, vocab.keys, built + faint)
                } finally { r.release() }
            }
            main.post {
                if (mine != run) return@post
                val (aloud, soft) = got.getOrElse { fail("The phone could not learn it: ${it.message ?: it.javaClass.simpleName}"); return@post }
                ctx.tuc.settings.learned = Learned(name, aloud, soft)
                active = false; run++
                ctx.tuc.jarvis.freeEar()
                tell(Step.Done(aloud.size + soft.size))
            }
        }, "tuc-lesson").apply { isDaemon = true }.start()
    }

    /** What the ear's own model writes for every version of every take. */
    private fun write(r: OnlineRecognizer, takes: List<ShortArray>): List<List<String>> = takes.flatMapIndexed { i, take ->
        VoiceLesson.versions(take, i).map { x ->
            val s = r.createStream()
            try {
                s.acceptWaveform(x, Endpointer.RATE); s.inputFinished()
                while (r.isReady(s)) r.decode(s)
                r.getResult(s).tokens.toList()
            } finally { s.release() }
        }
    }

    private fun recognizer() = OnlineRecognizer(ctx.assets, OnlineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = Endpointer.RATE, featureDim = 80),
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(encoder = "kws/encoder.int8.onnx", decoder = "kws/decoder.int8.onnx", joiner = "kws/joiner.int8.onnx"),
            tokens = "kws/tokens.txt", numThreads = 2, modelType = "zipformer2",
        ),
        endpointConfig = EndpointConfig(), enableEndpoint = false, decodingMethod = "modified_beam_search", maxActivePaths = 4,
    ))

    private companion object {
        const val BETWEEN_MS = 700L
        const val CHIME_MS = 350
    }
}

/** How this user says [name], in the pieces of the ear's model: spoken and whispered. */
data class Learned(val name: String, val spoken: List<String> = emptyList(), val whispered: List<String> = emptyList()) {
    fun text() = listOf(name, spoken.joinToString("/"), whispered.joinToString("/")).joinToString("\n")
    companion object {
        fun parse(t: String?): Learned? {
            val l = t?.split('\n')?.takeIf { it.size == 3 } ?: return null
            fun part(s: String) = s.split('/').filter { it.isNotBlank() }
            return Learned(l[0], part(l[1]), part(l[2]))
        }
    }
}

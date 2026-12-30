package com.tuc6.app.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tuc6.core.hear.Lift
import com.tuc6.core.hear.Tape
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone's quick ear, after nemotron-asr.cpp: a cache-aware streaming FastConformer with an RNN-T
 * decoder. It hears each half second once, keeps what it needs of it, and has the words almost as they
 * are said, on the phone itself. The model of that project weighs 464 MB and knows no Tagalog; this
 * one, by the same makers and of the same kind, is a quarter of it and hears a soft or whispered
 * English word just as well (docs/wake-eval.md).
 *
 * It knows English only: orders in English and the names of apps. What it makes of Tagalog is never
 * acted on for itself, only when it sounds like an order TUC knows ([com.tuc6.core.hear.KnownOrders])
 * or when another ear heard the same.
 */
object QuickEar {
    /** Loads the model; a test puts its own here. */
    interface Engine { fun begin(): Line; fun release() }
    /** One order. [words]: what was said so far. */
    interface Line { fun hear(x: FloatArray); fun end(); val words: String; fun close() }

    var engines: (Context) -> Engine = { FastConformer(QuickEarFiles.encoder(it).path, QuickEarFiles.decoder(it).path, QuickEarFiles.joiner(it).path, QuickEarFiles.tokens(it).path) }

    private val kept = Kept("tuc-quick-ear", { QuickEarFiles }, NEEDS, { engines(it) }, { it.release() })
    /** Why it does not work on this phone, for the settings screen. */
    val trouble: String get() = kept.trouble
    fun usable(ctx: Context) = kept.usable(ctx)
    fun warm(ctx: Context) = kept.warm(ctx)
    fun release() = kept.release()
    fun forgive() = kept.forgive()

    /** Writes the order on [tape] down while it is being said. */
    class Listener(private val ctx: Context, private val tape: Tape) {
        private val asked = AtomicBoolean()
        // From here on only on the ear's own thread.
        private var line: Line? = null
        private var sent = -1
        private val lift = Lift()

        /** The words so far, or null as long as there are none. */
        @Volatile var words: String? = null; private set

        /** Called again and again while the tape runs. */
        fun look() { if (tape.speaking && !asked.getAndSet(true)) kept.run(ctx) { e -> asked.set(false); hear(e, last = false) } }

        /** The tape is over. [told]: the last words are there; on another thread. */
        fun finish(told: () -> Unit) = kept.run(ctx) { e -> hear(e, last = true); told() }

        private fun hear(e: Engine?, last: Boolean) {
            if (e == null) return
            try {
                val l = line ?: e.begin().also { line = it }
                if (sent < 0) sent = tape.from
                // Whole steps of 10 ms, so that a quiet voice is lifted evenly.
                val pcm = tape.since(sent).let { if (last) it else it.copyOf(it.size / STEP * STEP) }
                if (pcm.isNotEmpty()) {
                    sent += pcm.size
                    lift.most = Lift.mostIn(tape.roomDb)
                    lift.process(pcm)
                    l.hear(FloatArray(pcm.size) { pcm[it] / 32768f })
                }
                if (last) { l.hear(FloatArray(AFTER)); l.end() }
                words = l.words.trim().ifBlank { words }
            } finally { if (last) { line?.close(); line = null } }
        }

        /** Nobody waits for it any more. */
        fun close() = kept.run(ctx) { line?.close(); line = null }
    }

    internal class FastConformer(encoder: String, decoder: String, joiner: String, tokens: String) : Engine {
        private val r = OnlineRecognizer(
            null,
            OnlineRecognizerConfig(modelConfig = OnlineModelConfig(transducer = OnlineTransducerModelConfig(encoder, decoder, joiner), tokens = tokens, numThreads = THREADS), enableEndpoint = false),
        )
        override fun begin(): Line = object : Line {
            private val s: OnlineStream = r.createStream()
            override fun hear(x: FloatArray) { s.acceptWaveform(x, RATE); go() }
            override fun end() { s.inputFinished(); go() }
            private fun go() { while (r.isReady(s)) r.decode(s) }
            override val words: String get() = r.getResult(s).text
            override fun close() = s.release()
        }
        override fun release() = r.release()
    }

    private const val RATE = 16000
    private const val STEP = 160
    private const val THREADS = 2
    /** Silence after the order: the last word comes out only when something follows it. */
    private const val AFTER = RATE * 7 / 10
    private const val NEEDS = 400_000_000L
}

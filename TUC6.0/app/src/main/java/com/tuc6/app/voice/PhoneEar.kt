package com.tuc6.app.voice

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.tuc6.core.hear.Lift
import com.tuc6.core.hear.Tape
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The phone's own ear: Omnilingual ASR by Meta, run by sherpa-onnx on the phone itself. It writes
 * down Tagalog and English letter by letter, also from a quiet voice, needs no internet and nothing
 * leaves the phone. It hears beside Gemini, not instead of it: what both wrote the same is certain
 * and is acted on at once ([com.tuc6.core.hear.TwoEars]); without internet it hears alone.
 *
 * It takes about half a gigabyte of memory, so it is loaded when someone starts to speak and let go
 * a few minutes after the last order.
 */
object PhoneEar {
    /** Writes down 16 kHz sound; a test puts its own here. */
    interface Engine { fun write(x: FloatArray): String; fun release() }

    /** Loads the model from its two files. */
    var engines: (Context) -> Engine = { Omnilingual(EarFiles.model(it), EarFiles.tokens(it)) }

    private val thread = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tuc-ear").apply { isDaemon = true } }
    private var engine: Engine? = null
    private var leaving: ScheduledFuture<*>? = null
    /** Why it does not work on this phone, for the settings screen. */
    @Volatile var trouble = ""; private set

    /** Too little memory was free just now: until then others hear. */
    @Volatile private var shortUntil = 0L

    fun usable(ctx: Context) = trouble.isEmpty() && SystemClock.elapsedRealtime() >= shortUntil && EarFiles.ready(ctx)

    /** Someone is about to speak. */
    fun warm(ctx: Context) { if (usable(ctx)) { val app = ctx.applicationContext; thread.execute { load(app); stay() } } }

    /** [pcm], from a room of [roomDb], written down; [told] gets the words on the ear's own thread, "" when there are none. Not [wanted] any more when its turn comes: skipped. */
    fun write(ctx: Context, pcm: ShortArray, roomDb: Float, wanted: () -> Boolean = { true }, told: (String) -> Unit) {
        val app = ctx.applicationContext
        thread.execute {
            if (!wanted()) return@execute
            val said = try {
                val e = load(app)
                if (e == null) "" else tidy(e.write(ready(pcm, roomDb)))
            } catch (t: Throwable) { broken(t); "" }
            stay()
            told(said)
        }
    }

    /** Lets go of the memory. */
    fun release() { thread.execute { leaving?.cancel(false); runCatching { engine?.release() }; engine = null } }

    /** Files were fetched again, or a test starts. */
    fun forgive() { trouble = ""; shortUntil = 0L }

    private fun load(ctx: Context): Engine? {
        engine?.let { return it }
        if (!usable(ctx)) return null
        if (!roomFor(ctx)) { shortUntil = SystemClock.elapsedRealtime() + SHORT_MS; return null }
        return try { engines(ctx).also { engine = it } } catch (t: Throwable) { broken(t); null }
    }

    /** Loading it must not push other apps, or TUC itself, out of memory. */
    private fun roomFor(ctx: Context): Boolean {
        val m = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return m.totalMem <= 0 || !m.lowMemory && m.availMem - m.threshold > NEEDS
    }

    private fun stay() { leaving?.cancel(false); leaving = thread.schedule({ runCatching { engine?.release() }; engine = null }, IDLE_MIN, TimeUnit.MINUTES) }

    private fun broken(t: Throwable) {
        // Also catches UnsatisfiedLinkError and a model this library cannot read.
        Log.e("TUC-ear", "ear", t)
        trouble = t.message?.take(120) ?: t.javaClass.simpleName
        runCatching { engine?.release() }; engine = null
    }

    /** [pcm] as the model hears it best: lifted, with silence around it. */
    internal fun ready(pcm: ShortArray, roomDb: Float): FloatArray {
        val y = Lift.all(pcm, roomDb)
        return FloatArray(y.size + 2 * AROUND) { i -> if (i - AROUND in y.indices) y[i - AROUND] / 32768f else 0f }
    }

    /** It knows 1,600 languages; letters of a script nobody here writes in are a mishearing. */
    internal fun tidy(t: String): String {
        val letters = t.filter { it.isLetter() }
        val latin = letters.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }
        return if (letters.isEmpty() || latin < letters.length * 0.8f) "" else t.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * One order, heard while it is being said: each time the voice pauses, what was said so far is
     * written down, so the words are there when the order turns out to be over. Main thread only,
     * except [words].
     */
    class Listener(private val ctx: Context, private val tape: Tape) {
        private class Try(val end: Int) { @Volatile var words: String? = null }
        @Volatile private var last: Try? = null

        /** Called again and again while the tape runs. */
        fun look() { if (tape.speaking && tape.quietMs >= PAUSE_MS) hear() }

        private fun hear(told: (() -> Unit)? = null): Try {
            val end = tape.saidTo
            last?.takeIf { end - it.end in -NEAR..NEAR }?.let { t -> if (told != null) thread.execute { told() }; return t }
            val from = tape.from
            val pcm = tape.since(from).let { it.copyOf(minOf(it.size, end - from + TAIL)) }
            val t = Try(end).also { last = it }
            // On a slow phone the voice may have gone on meanwhile: then only the newest is worth the work.
            write(ctx, pcm, tape.roomDb, wanted = { last === t }) { said -> t.words = said; told?.invoke() }
            return t
        }

        /** The tape is over. [told]: the words are there ([words]); on another thread. */
        fun finish(told: () -> Unit) { hear(told) }

        /** What was said, or null while it is still being written down. */
        val words: String? get() = last?.words
    }

    internal class Omnilingual(model: File, tokens: File) : Engine {
        private val r = OfflineRecognizer(
            null,
            OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    omnilingual = OfflineOmnilingualAsrCtcModelConfig(model.path),
                    tokens = tokens.path,
                    numThreads = THREADS,
                ),
            ),
        )
        override fun write(x: FloatArray): String {
            val s = r.createStream()
            try { s.acceptWaveform(x, RATE); r.decode(s); return r.getResult(s).text } finally { s.release() }
        }
        override fun release() = r.release()
    }

    private const val RATE = 16000
    private const val THREADS = 2
    /** Silence before and after: without it, it writes nothing for half of all short orders (docs/wake-eval.md). */
    private const val AROUND = RATE
    /** A quiet this long may be the end. */
    private const val PAUSE_MS = 260
    /** The same end of the same words, in samples. */
    private const val NEAR = RATE / 10
    private const val TAIL = RATE / 4
    private const val IDLE_MIN = 3L
    private const val SHORT_MS = 60_000L
    private const val NEEDS = 700_000_000L
}

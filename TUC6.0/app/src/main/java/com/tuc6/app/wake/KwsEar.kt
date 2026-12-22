package com.tuc6.app.wake

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tuc6.core.hear.NoiseFloor
import com.tuc6.core.hear.Tape
import com.tuc6.core.wake.Agc
import com.tuc6.core.wake.WakeSensitivity
import com.tuc6.core.wake.WakeWords
import kotlin.math.abs

/**
 * The on-device ear, with no key and no internet: sherpa-onnx keyword spotting on the phone's own
 * microphone. It listens all the time, without the gaps the speech recognizer has between phrases.
 * A quiet voice is lifted by [Agc] before the model hears it, so the name need not be shouted.
 *
 * Runs on its own thread. [onName] and [onBroken] are posted to the main thread.
 */
class KwsEar(
    private val ctx: Context,
    /** The name was heard. With a tape, the microphone stays open and what follows is recorded on it. */
    private val onName: (Tape?) -> Unit,
    /** Asked at that moment, on the listening thread: record what follows? */
    private val keepOpen: () -> Boolean = { false },
    private val onBroken: (String) -> Unit,
) {
    /** How loud the microphone hears you right now, 0..1, before the gain. */
    @Volatile var level = 0f; private set
    @Volatile var lastError = ""; private set
    /** A note about the name (one the model cannot spell is replaced by "Jarvis"). */
    @Volatile var note = ""; private set
    /** When the name was last heard (SystemClock.elapsedRealtime), 0 = never. */
    @Volatile var heardAt = 0L; private set
    val running: Boolean get() = go && worker?.isAlive == true

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    @Volatile private var go = false
    /** Each start gets a number; an older thread still finishing sees it is not the current one and ends. */
    @Volatile private var generation = 0
    private var worker: Thread? = null
    // Used only inside synchronized(lock), by one thread at a time.
    private var spotter: KeywordSpotter? = null
    private var builtFor: WakeSensitivity? = null
    private val vocab by lazy {
        runCatching { WakeWords.parseVocab(ctx.assets.open("kws/vocab.txt").bufferedReader().use { it.readText() }) }.getOrDefault(emptyMap())
    }

    /** Starts listening (loading the model first if needed). Call on the main thread. */
    fun start(name: String, sensitivity: WakeSensitivity) {
        if (running) return
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lastError = "no microphone permission"; return
        }
        go = true
        val mine = ++generation
        worker = Thread({ synchronized(lock) { run(name, sensitivity, mine) } }, "tuc-wake").apply { isDaemon = true; start() }
    }

    /** Lets go of the microphone. Returns at once; the thread ends within one 100 ms read. */
    fun stop() { go = false }

    /** Stops and frees the model (TUC is being turned off). */
    fun release() {
        go = false
        Thread { synchronized(lock) { runCatching { spotter?.release() }; spotter = null; builtFor = null } }.start()
    }

    private fun current(mine: Int) = go && generation == mine

    private fun run(name: String, sensitivity: WakeSensitivity, mine: Int) {
        if (!current(mine)) return
        val spot = try { spotterFor(sensitivity) } catch (t: Throwable) {
            // Also catches UnsatisfiedLinkError on a phone the native library does not support.
            Log.e(TAG, "load", t)
            if (generation == mine) go = false
            val why = "could not load on-device listening (${t.message ?: t.javaClass.simpleName})"
            lastError = why
            main.post { onBroken(why) }
            return
        }
        var stream = spot.createStream(keywordsFor(name))
        if (stream.ptr == 0L) {
            // The spotter refused the name's pieces: keep listening for "Jarvis" alone.
            note = "\"$name\": I cannot listen for this name on the phone; use \"Jarvis\"."
            stream = spot.createStream("")
        }
        try {
            while (current(mine)) {
                if (!listen(spot, stream, mine) && current(mine)) SystemClock.sleep(RETRY_MS)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "listen", t)
            lastError = "listening: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            stream.release()
            level = 0f
        }
    }

    /**
     * Keywords for the stream. "Jarvis" is built into the model's keyword file and always works;
     * another name is added to it. A name with no pieces leaves only "Jarvis".
     */
    private fun keywordsFor(name: String): String {
        note = ""
        if (WakeWords.normalize(name) == "JARVIS") return ""
        val lines = WakeWords.lines(name, vocab)
        if (lines.isEmpty()) { note = "\"$name\": I cannot listen for this name on the phone; use \"Jarvis\"."; return "" }
        return lines.joinToString("/")
    }

    private fun spotterFor(s: WakeSensitivity): KeywordSpotter {
        spotter?.let { if (builtFor == s) return it; runCatching { it.release() } }
        spotter = null
        // A missing file must fail here, as an exception, and not deep inside the native code.
        for (f in FILES) ctx.assets.open("kws/$f").close()
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(encoder = "kws/encoder.int8.onnx", decoder = "kws/decoder.int8.onnx", joiner = "kws/joiner.int8.onnx"),
                tokens = "kws/tokens.txt",
                numThreads = 1,
                modelType = "zipformer2",
            ),
            maxActivePaths = 4,
            keywordsFile = "kws/keywords.txt",
            keywordsScore = s.boost,
            keywordsThreshold = s.threshold,
            numTrailingBlanks = 1,
        )
        return KeywordSpotter(ctx.assets, config).also { spotter = it; builtFor = s }
    }

    /** One session with the microphone. False if it could not be opened (another app may hold it). */
    @SuppressLint("MissingPermission")
    private fun listen(spot: KeywordSpotter, stream: OnlineStream, mine: Int): Boolean {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // VOICE_RECOGNITION: tuned for speech recognisers, with no phone-call processing in the way.
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2 * 4))
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release(); lastError = "cannot open the microphone (another app may be using it)"; return false
        }
        try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { lastError = "another app is using the microphone"; return false }
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            lastError = ""
            hear(spot, stream, rec, mine)
            return true
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    private fun hear(spot: KeywordSpotter, stream: OnlineStream, rec: AudioRecord, mine: Int) {
        val pcm = ShortArray(CHUNK)
        val agc = Agc()
        val floor = NoiseFloor()
        var tape: Tape? = null
        /** The last moment, which holds the end of the name and what was said before the spotter was sure of it. */
        val recent = ShortArray(HEAD); var filled = 0
        try {
        var silentSince = SystemClock.elapsedRealtime()
        while (current(mine)) {
            val n = rec.read(pcm, 0, CHUNK)
            if (n < 0) { lastError = "lost the microphone (code $n)"; return }
            if (n == 0) continue
            val x = FloatArray(n)
            var peak = 0f
            for (i in 0 until n) { val v = pcm[i] / 32768f; x[i] = v; val a = abs(v); if (a > peak) peak = a }
            level = level * 0.5f + peak * 0.5f
            if (tape?.add(pcm, n) == false) tape = null
            if (tape != null) continue // an order is being said: the name is not listened for
            recent.copyInto(recent, 0, n); pcm.copyInto(recent, HEAD - n, 0, n); filled = minOf(HEAD, filled + n)
            floor.add(NoiseFloor.loudness(pcm, 0, n), n * 1000 / RATE)
            // Exact zeros for seconds: Android is giving the microphone to someone else (a call, a recording).
            val now = SystemClock.elapsedRealtime()
            if (peak > 0f) { silentSince = now; if (lastError.startsWith(MUTED)) lastError = "" }
            else if (now - silentSince > 3000) lastError = "$MUTED (a call, a recording or another app)"
            agc.process(x, n)
            stream.acceptWaveform(x, RATE)
            while (current(mine) && spot.isReady(stream)) {
                spot.decode(stream)
                if (spot.getResult(stream).keyword.isNotBlank()) {
                    spot.reset(stream)
                    if (now - heardAt > REPEAT_MS) {
                        heardAt = now
                        tape = if (runCatching(keepOpen).getOrDefault(false)) Tape(floor, recent.copyOfRange(HEAD - filled, HEAD)) else null
                        val t = tape
                        main.post { onName(t) }
                        filled = 0
                    }
                }
            }
        }
        } finally { tape?.cut() }
    }

    companion object {
        private const val TAG = "TUC-kws"
        private const val RATE = 16000
        /** 100 ms of sound per read. */
        private const val CHUNK = 1600
        private const val HEAD = 8 * CHUNK
        private const val RETRY_MS = 2000L
        /** One "Jarvis" is one call, even if the model hears it twice. */
        private const val REPEAT_MS = 1500L
        private const val MUTED = "the microphone hears nothing"
        private val FILES = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "keywords.txt")
    }
}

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
import com.tuc6.core.hear.Tape
import com.tuc6.core.wake.Agc
import com.tuc6.core.wake.NameNet
import com.tuc6.core.wake.SecondLook
import com.tuc6.core.wake.WakeSensitivity
import com.tuc6.core.wake.WakeWords
import kotlin.math.abs

/**
 * The on-device ear, with no key and no internet: sherpa-onnx keyword spotting on the phone's own
 * microphone. It listens all the time, without the gaps the speech recognizer has between phrases,
 * and twice whenever someone starts to speak ([SecondLook]). A quiet voice, down to a whisper, is
 * lifted by [Agc] before the model hears it, so the name need not be shouted. For "Jarvis" TUC's own
 * detector listens beside it ([NameNet]), which has learned the name in whispers too.
 *
 * Runs on its own thread. [onName] and [onBroken] are posted to the main thread.
 */
class KwsEar(
    private val ctx: Context,
    /** The name was heard. With a tape, the microphone stays open and what follows is recorded on it. */
    private val onName: (Tape?) -> Unit,
    /** Asked at that moment, on the listening thread: record what follows? */
    private val keepOpen: () -> Boolean = { false },
    /** Asked all the time: is TUC doing something that a plain "stop" should end? */
    private val stoppable: () -> Boolean = { false },
    /** "Stop" was said, without the name. */
    private val onStop: () -> Unit = {},
    private val onBroken: (String) -> Unit,
) {
    /** How far your voice rises above the room right now, 0..1. */
    @Volatile var level = 0f; private set
    /** Someone whispers right now. */
    @Volatile var whisper = false; private set
    /** The name was whispered when it was last heard. */
    @Volatile var whispered = false; private set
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
    /** TUC's own detector of "Jarvis"; without its file the spotter listens alone. */
    private val net by lazy { runCatching { NameNet(ctx.assets.open("kws/jarvis.bin")) }.onFailure { Log.e(TAG, "net", it) }.getOrNull() }
    private val vocab by lazy {
        runCatching { WakeWords.parseVocab(ctx.assets.open("kws/vocab.txt").bufferedReader().use { it.readText() }) }.getOrDefault(emptyMap())
    }

    /** Starts listening (loading the model first if needed). Call on the main thread. */
    fun start(name: String, sensitivity: WakeSensitivity, whispers: Boolean, learned: Learned? = null) {
        if (running) return
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lastError = "no microphone permission"; return
        }
        go = true
        val mine = ++generation
        worker = Thread({ synchronized(lock) { run(name, sensitivity, whispers, learned, mine) } }, "tuc-wake").apply { isDaemon = true; start() }
    }

    /** Lets go of the microphone. Returns at once; the thread ends within one 100 ms read. */
    fun stop() { go = false }

    /** Stops and frees the model (TUC is being turned off). */
    fun release() {
        go = false
        Thread { synchronized(lock) { runCatching { spotter?.release() }; spotter = null; builtFor = null } }.start()
    }

    private fun current(mine: Int) = go && generation == mine

    private fun run(name: String, sensitivity: WakeSensitivity, whispers: Boolean, learned: Learned?, mine: Int) {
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
        val known = keywordsFor(name)
        // The user's own way to say it, on top of the usual spellings.
        val own = learned?.spoken.orEmpty().map { "$it @${WakeWords.normalize(name).replace(' ', '_').ifEmpty { "JARVIS" }}" }
        val lines = (listOf(known) + own).filter { it.isNotEmpty() }.joinToString("/")
        var stream = spot.createStream(lines)
        if (stream.ptr == 0L) {
            // The spotter refused the name's pieces: keep listening for "Jarvis" alone.
            note = "\"$name\": I cannot listen for this name on the phone; use \"Jarvis\"."
            stream = spot.createStream("")
        }
        // Turned down to Low, it woke by mistake: then the easily confused spellings of a whisper stay out.
        val whispered = if (whispers && sensitivity != WakeSensitivity.LOW) WakeWords.whispered(name, vocab) + learned?.whispered.orEmpty().map { "$it @${WakeWords.WHISPER}" } else emptyList()
        val ears = Ears(spot, stream, lines, (listOf(lines) + whispered).filter { it.isNotEmpty() }.joinToString("/").takeIf { whispered.isNotEmpty() })
        // It knows only this one name.
        val detector = net?.takeIf { WakeWords.normalize(name) == "JARVIS" }
        val sure = sensitivity.sure
        try {
            while (current(mine)) {
                if (!listen(ears, detector, sure, mine) && current(mine)) SystemClock.sleep(RETRY_MS)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "listen", t)
            lastError = "listening: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            ears.release()
            level = 0f; whisper = false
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
    private fun listen(ears: Ears, own: NameNet?, sure: Float, mine: Int): Boolean {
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
            hear(ears, own, sure, rec, mine)
            return true
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    /**
     * The spotter with its two streams: [stream] never stops, and a second one starts over from the
     * beginning of each new voice. [whispered]: the keywords of the second one while someone
     * whispers, null when whispers are not listened for.
     */
    private inner class Ears(private val spot: KeywordSpotter, private val stream: OnlineStream, private val spoken: String, private val whispered: String?) {
        val whispers: Boolean get() = whispered != null
        private var second: OnlineStream? = null
        /** Listens for "stop" beside the name, while there is something to stop. */
        private var third: OnlineStream? = null
        private var stops = false

        /** True when "stop" was in this piece. [now]: there is something to stop. */
        fun stop(x: FloatArray, take: SecondLook.Take?, now: Boolean): Boolean {
            if (!now) { if (stops) { third?.release(); third = null; stops = false }; return false }
            // Starts over with each new voice, so that the word is never cut by the spotter's own restarts.
            if (!stops || take != null) { third?.release(); third = spot.createStream(WakeWords.STOP_LINE).takeIf { it.ptr != 0L }; stops = true }
            val s = third ?: return false
            return spots(s, take?.sound ?: x) == WakeWords.STOP
        }

        /** Hears one more piece, lifted already. True when the name was in it. */
        fun hear(x: FloatArray, take: SecondLook.Take?, look: SecondLook): Boolean {
            val first = spots(stream, x) != null
            if (take != null) begin(take) else if (!look.open) end()
            val s = second ?: return first
            var said = spots(s, take?.sound ?: x)
            if (said == WakeWords.WHISPER && !look.whispering()) {
                // "Java is", said aloud: once more, with the spellings of a voice only.
                val voice = look.asVoice()
                begin(voice)
                said = second?.let { spots(it, voice.sound) }
            }
            return first || said != null
        }

        private fun begin(take: SecondLook.Take) {
            end()
            second = spot.createStream(if (take.whisper && whispered != null) whispered else spoken).takeIf { it.ptr != 0L }
        }

        /** The keyword that was heard, or null. */
        private fun spots(s: OnlineStream, x: FloatArray): String? {
            var heard: String? = null
            s.acceptWaveform(x, RATE)
            while (spot.isReady(s)) {
                spot.decode(s)
                val k = spot.getResult(s).keyword
                if (k.isNotBlank()) { heard = k; spot.reset(s) }
            }
            return heard
        }

        /** The second stream has done its work. */
        fun end() { second?.release(); second = null }
        fun release() { end(); third?.release(); third = null; stream.release() }
    }

    private fun hear(ears: Ears, own: NameNet?, sure: Float, rec: AudioRecord, mine: Int) {
        val pcm = ShortArray(CHUNK)
        val agc = Agc(maxGain = if (ears.whispers) WHISPER_GAIN else VOICE_GAIN)
        var look = SecondLook()
        var tape: Tape? = null
        try {
            own?.clear()
            var quiet = AFTER + 1
            var silentSince = SystemClock.elapsedRealtime()
            while (current(mine)) {
                val n = rec.read(pcm, 0, CHUNK)
                if (n < 0) { lastError = "lost the microphone (code $n)"; return }
                if (n == 0) continue
                val order = tape
                if (order != null) { // an order is being said: the name is not listened for
                    level = order.level; whisper = order.whisper
                    if (order.add(pcm, n)) continue
                    tape = null
                    look = SecondLook(look.floor) // what was before the order is long over
                    own?.clear()
                }
                val x = FloatArray(n)
                var peak = 0f
                for (i in 0 until n) { val v = pcm[i] / 32768f; x[i] = v; val a = abs(v); if (a > peak) peak = a }
                // Exact zeros for seconds: Android is giving the microphone to someone else (a call, a recording).
                val now = SystemClock.elapsedRealtime()
                if (peak > 0f) { silentSince = now; if (lastError.startsWith(MUTED)) lastError = "" }
                else if (now - silentSince > 3000) lastError = "$MUTED (a call, a recording or another app)"
                own?.add(x, n) // as the microphone gave it: it goes by the shape of the sound, not its loudness
                agc.process(x, n)
                val take = look.add(pcm, x, n)
                level = level * 0.5f + (look.over / 30f).coerceIn(0f, 1f) * 0.5f
                whisper = look.speaking && look.whispering()
                if (ears.stop(x, take, stoppable())) main.post { onStop() }
                val spotted = ears.hear(x, take, look)
                if (look.speaking) quiet = 0 else quiet++
                val known = own != null && quiet <= AFTER && (ears.whispers || !look.whispering()) && own.score() >= sure
                if (!spotted && !known) continue
                ears.end(); look.done()
                if (now - heardAt <= REPEAT_MS) continue
                heardAt = now
                whispered = look.whispering()
                if (runCatching(keepOpen).getOrDefault(false)) tape = Tape(look.floor, look.last(HEAD), whispered)
                val t = tape
                main.post { onName(t) }
            }
        } finally { ears.end(); tape?.cut() }
    }

    companion object {
        private const val TAG = "TUC-kws"
        private const val RATE = 16000
        /** 100 ms of sound per read. */
        private const val CHUNK = 1600
        /** The last moment, which holds the end of the name and what was said before the spotter was sure of it. */
        private const val HEAD = 8 * CHUNK
        /** Enough for a whisper at arm's length; without whispers, for a soft voice. */
        private const val WHISPER_GAIN = 150f
        private const val VOICE_GAIN = 12f
        /** So many pieces after the last sound the name is still looked for. */
        private const val AFTER = 3
        private const val RETRY_MS = 2000L
        /** One "Jarvis" is one call, even if the model hears it twice. */
        private const val REPEAT_MS = 1500L
        private const val MUTED = "the microphone hears nothing"
        private val FILES = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "keywords.txt")
    }
}

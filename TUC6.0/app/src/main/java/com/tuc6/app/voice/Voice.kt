package com.tuc6.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.tuc6.app.tuc
import com.tuc6.core.agent.Spoken
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Tape
import com.tuc6.core.read.Reading
import java.util.Locale

/**
 * Ears and mouth, on the phone's own engines (AndroMate used termux-speech-to-text and
 * termux-tts-speak; this is the same pair as Android APIs). A Filipino voice reads Tagalog and Taglish,
 * an English one reads English ([Spoken]). Hears Filipino, English and Taglish: with Gemini's ears
 * when it can ([SmartEars]), else with the phone's recognizer, whose several guesses are weighed
 * against what is on this phone ([Hearing]). Call from the main thread.
 */
class Voice(private val context: Context) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    /** The phone's Filipino voices, best first. Empty until the speech engine is ready, or when it has none. */
    var filipinoVoices: List<android.speech.tts.Voice> = emptyList(); private set
    /** The speech engine has answered: [filipinoVoices] can be trusted. */
    val ready: Boolean get() = ttsReady
    private var googleFailed = false

    init { start(engine = null) }

    /** [engine] null: the phone's own choice. If that one cannot speak Filipino, Google's is used when it is there. */
    private fun start(engine: String?) {
        ttsReady = false; rate = 1f
        tts = TextToSpeech(context, { status -> main.post { started(status == TextToSpeech.SUCCESS, engine) } }, engine)
    }

    private fun started(ok: Boolean, engine: String?) {
        val t = tts ?: return
        if (engine == null && !googleFailed && !(ok && speaksFilipino(t)) && t.defaultEngine != GOOGLE && t.engines.any { it.name == GOOGLE }) {
            t.shutdown(); start(GOOGLE); return
        }
        if (!ok && engine != null) { googleFailed = true; t.shutdown(); start(null); return }
        ttsReady = ok
        if (ok) readVoices(t)
    }

    private fun readVoices(t: TextToSpeech) {
        filipinoVoices = VoicePick.filipino(runCatching { t.voices }.getOrNull().orEmpty())
    }

    /** Back from the phone's settings or the Play Store: a voice may have been added. */
    fun refresh() {
        val t = tts ?: return
        if (!ttsReady || speaking) return
        readVoices(t)
        if (filipinoVoices.isEmpty() && !speaksFilipino(t)) { googleFailed = false; t.shutdown(); start(null) }
    }

    private fun speaksFilipino(t: TextToSpeech) = t.isLanguageAvailable(FIL_PH) >= TextToSpeech.LANG_AVAILABLE

    /** The answer being said is in Filipino: its later sentences keep that voice, so one person says it all. */
    private var inFilipino = false
    /** An online voice failed: until then the phone's own voices speak. */
    private var offlineUntil = 0L

    /** The voice for [s]: [filipino] when it is known, else by the words. With the answer language set to Filipino, one voice says everything, "Yes?" too. */
    private fun tune(t: TextToSpeech, s: String, add: Boolean, filipino: Boolean?) {
        inFilipino = filipino ?: (context.tuc.tagalog || (add && inFilipino) || Spoken.filipino(s) == true)
        if (inFilipino) {
            val usable = filipinoVoices.filter { !it.isNetworkConnectionRequired || android.os.SystemClock.elapsedRealtime() >= offlineUntil }
            val v = usable.firstOrNull { it.name == context.tuc.settings.filipinoVoice } ?: usable.firstOrNull()
            if (v != null && t.setVoice(v) == TextToSpeech.SUCCESS) return
            if (speaksFilipino(t)) { t.language = FIL_PH; return }
        }
        t.language = if (t.isLanguageAvailable(Locale.US) >= 0) Locale.US else Locale.getDefault()
    }

    private var session: Session? = null
    private val smart by lazy { SmartEars(context) }
    /** The order being said now is whispered. The phone's own recognizer does not tell. */
    val whispered: Boolean get() = smart.whispered

    /**
     * Hears one sentence. [onReady] runs when the microphone is really open (speak from here on),
     * [onPartial] gets the words so far, [onLevel] how loud they are (0..1), [onText] the sentence,
     * [onError] a short reason. [afterMs]: wait first, for another listener to let the microphone go.
     * [tape]: the wake ear is recording already. [onAgain]: Gemini could not listen, so the phone's
     * recognizer is about to: the microphone must be free, and the sentence said once more.
     */
    fun listen(
        onReady: () -> Unit = {}, onPartial: (String) -> Unit = {}, onLevel: (Float) -> Unit = {},
        onError: (String) -> Unit = {}, afterMs: Long = 0, tape: Tape? = null, onAgain: () -> Unit = {}, onText: (String) -> Unit,
    ) {
        session?.drop()
        if (tape == null && !SmartEars.usable(context)) { smart.drop(); phone(onReady, onPartial, onLevel, onError, afterMs, onText); return }
        smart.listen(tape, afterMs, onReady, onPartial, onLevel, onNothing = onError, onBroken = { why ->
            onAgain()
            onPartial("$why Say it again after the chime.")
            phone(onReady, onPartial, onLevel, onError, MIC_FREE_MS, onText)
        }, onText = onText)
    }

    /** With the phone's own recognizer. */
    private fun phone(onReady: () -> Unit, onPartial: (String) -> Unit, onLevel: (Float) -> Unit, onError: (String) -> Unit, afterMs: Long, onText: (String) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { onError("This phone has no speech recognizer. Install or turn on the Google app."); return }
        session = Session(onReady, onPartial, onLevel, onError, onText).also { it.open(afterMs) }
    }

    /**
     * One sentence, however the phone's recognizer stumbles over it: words it heard but did not
     * confirm still count, a false start is tried once more, a missing Filipino pack falls back to
     * English, and a recognizer that never answers is given up on.
     */
    private inner class Session(
        private val onReady: () -> Unit, private val onPartial: (String) -> Unit, private val onLevel: (Float) -> Unit,
        private val onError: (String) -> Unit, private val onText: (String) -> Unit,
    ) : RecognitionListener {
        private var partial = ""
        private var again = false
        private var told = false
        private var over = false
        private val giveUp = Runnable { settle("The speech recognizer did not answer. Try again.") }

        fun open(afterMs: Long) { main.postDelayed({ if (!over) start() }, afterMs) }

        private fun start() {
            partial = ""
            recognizer?.destroy()
            runCatching {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(this); it.startListening(intent()) }
            }.onFailure { fail("The speech recognizer did not start: ${it.message}") }
            alive(SILENT_MS)
        }

        private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            val lang = if (noFilipino) ENGLISH else context.tuc.settings.voiceLanguage
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", if (lang == ENGLISH) arrayOf("en-PH", "fil-PH") else arrayOf("en-US", "en-PH"))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Its other guesses too: the right one is often the second ("iyon ang ilaw" / "i-on ang ilaw").
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (android.os.Build.VERSION.SDK_INT >= 33)
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(Hearing.vocabulary(context.tuc.chat.choice?.choices.orEmpty())))
            // Long enough to breathe in the middle of a sentence without being cut off.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
        }

        /** Nothing more within [ms]: use the words there are, or stop waiting. */
        private fun alive(ms: Long) { main.removeCallbacks(giveUp); main.postDelayed(giveUp, ms) }

        private fun settle(why: String) { if (partial.isNotBlank()) finish(partial) else fail(why) }
        private fun finish(vararg guesses: String) { if (over) return; drop(); onText(Hearing.best(guesses.toList(), Names.now(), context.tuc.settings.wakeName)) }
        fun fail(why: String) { if (over) return; drop(); onError(why) }

        /** Ends without telling anyone. */
        fun drop() { over = true; main.removeCallbacks(giveUp); runCatching { recognizer?.cancel() } }

        private fun guesses(b: Bundle) = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
        private fun words(b: Bundle) = guesses(b).firstOrNull().orEmpty()

        override fun onReadyForSpeech(params: Bundle?) { if (!over && !told) { told = true; onReady() } }
        override fun onRmsChanged(rmsdB: Float) { if (!over) onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
        override fun onPartialResults(partial: Bundle) {
            val w = words(partial)
            if (over || w.isBlank()) return
            this.partial = w; alive(SILENT_MS); onPartial(w)
        }
        /** The sentence is over; the final wording should follow at once, else the words so far are it. */
        override fun onEndOfSpeech() { if (!over && partial.isNotBlank()) alive(FINAL_MS) }
        override fun onResults(results: Bundle) { val g = guesses(results); if (g.isNotEmpty()) finish(*g.toTypedArray()) else settle(NOTHING) }

        override fun onError(error: Int) {
            if (over) return
            when {
                partial.isNotBlank() -> finish(partial)
                error in NO_LANGUAGE && !noFilipino -> { noFilipino = true; open(100) }
                error in STUMBLES && !again -> { again = true; open(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 500 else 150) }
                else -> fail(reason(error))
            }
        }
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun reason(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "The phone's speech recognizer needs internet, and it could not connect."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The microphone is not allowed. Allow it for TUC6.0 and for the Google app."
        SpeechRecognizer.ERROR_AUDIO -> "Another app is using the microphone."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> NOTHING
        else -> "$NOTHING (code $error)"
    }

    /** This phone has no Filipino speech pack: English hears the rest. */
    private var noFilipino = false

    private val pending = mutableMapOf<String, () -> Unit>()
    private var counter = 0

    /**
     * Speaks [text], or adds it after what is being said ([add]: the next sentence of the same answer).
     * However long it is: the engine takes about 4000 letters at once, so a long text goes in sentences.
     * [filipino]: which voice, when it is known. [onDone] runs on the main thread when it has been
     * said (or at once if it cannot be).
     */
    fun say(text: String, add: Boolean = false, filipino: Boolean? = null, onDone: (() -> Unit)? = null) {
        // A page being read says its own language and stays as it is; TUC's own sentences are said in yours.
        val own = if (filipino == null) context.tuc.phrase(text) else text
        val pieces = if (own.length > LONG) Reading.lines(own).ifEmpty { listOf(own) } else listOf(own)
        pieces.forEachIndexed { i, p -> speak(p, add || i > 0, filipino, again = false, onDone.takeIf { i == pieces.lastIndex }) }
    }

    private var factor = 1f
    /** The rate the engine was given; 1 is the phone's own. */
    private var rate = 1f
    /** How fast to speak, against how he always speaks (1). */
    fun pace(factor: Float) { this.factor = factor; pace() }
    private fun pace() {
        val want = factor * context.tuc.settings.voicePace
        if (want == rate) return
        val own = runCatching { android.provider.Settings.Secure.getInt(context.contentResolver, android.provider.Settings.Secure.TTS_DEFAULT_RATE, 100) }.getOrDefault(100)
        if (runCatching { tts?.setSpeechRate(own / 100f * want) }.isSuccess) rate = want
    }
    private val loudness = Loudness(context)

    /** [again]: an online voice could not say it, so this is the second and last try. */
    private fun speak(text: String, add: Boolean, filipino: Boolean?, again: Boolean, onDone: (() -> Unit)?) {
        val t = tts
        val s = Spoken.readable(text)
        if (!ttsReady || t == null || s.isBlank()) { onDone?.let { main.post(it) }; return }
        tune(t, s, add, filipino)
        pace()
        val online = !again && t.voice?.isNetworkConnectionRequired == true
        val id = "tuc${counter++}"
        if (onDone != null) synchronized(pending) { pending[id] = onDone }
        t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) {
                // No internet for an online voice: the sentence is said again by one on the phone.
                if (online && utteranceId == id) main.post {
                    offlineUntil = android.os.SystemClock.elapsedRealtime() + OFFLINE_MS
                    val cb = synchronized(pending) { pending.remove(id) }
                    speak(s, add = true, filipino, again = true, onDone = cb)
                } else finish(utteranceId)
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        })
        if (t.speak(s, if (add) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, loudness.up(), id) != TextToSpeech.SUCCESS) finish(id)
        if (onDone != null) expect(id, 1500L + s.length * 90L)
    }

    /** A speech engine that never reports back must not leave TUC deaf; one that is only slow is waited for. */
    private fun expect(id: String, ms: Long, more: Int = 60) {
        main.postDelayed({ if (more > 0 && synchronized(pending) { id in pending } && speaking) expect(id, 1000, more - 1) else finish(id) }, ms)
    }

    private fun finish(id: String?) {
        loudness.down { speaking }
        val cb = synchronized(pending) { pending.remove(id ?: return) } ?: return
        main.post(cb)
    }

    /** TUC is talking right now. */
    val speaking: Boolean get() = runCatching { tts?.isSpeaking == true }.getOrDefault(false)

    /** Stops talking only (the wake name heard while TUC speaks means "listen to me"). */
    fun hush() { runCatching { tts?.stop() } }

    fun stop() { tts?.stop(); session?.fail(NOTHING); smart.cancel() }

    fun release() { session?.drop(); smart.drop(); recognizer?.destroy(); tts?.shutdown(); loudness.release(); recognizer = null; tts = null }

    private companion object {
        const val ENGLISH = "en-US"
        const val LONG = 900
        const val MIC_FREE_MS = 250L
        /** Speech Services by Google: the engine that has Filipino. */
        const val GOOGLE = "com.google.android.tts"
        val FIL_PH = Locale("fil", "PH")
        const val OFFLINE_MS = 5 * 60_000L
        const val NOTHING = "I did not hear you."
        /** No sign of life from the recognizer for this long: it is stuck. */
        const val SILENT_MS = 9_000L
        /** After you stop talking, how long the final wording may take. */
        const val FINAL_MS = 1_200L
        /** Android 12's codes for a language the recognizer does not have. */
        val NO_LANGUAGE = setOf(12, 13)
        val STUMBLES = setOf(
            SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER, 11 /* server disconnected */,
        )
    }
}

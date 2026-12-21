package com.tuc6.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.tuc6.app.tuc
import java.util.Locale

/**
 * Ears and mouth, on the phone's own engines (AndroMate used termux-speech-to-text and
 * termux-tts-speak; this is the same pair as Android APIs). Speaks English unless the answer language
 * is set to Filipino; hears Filipino, English and Taglish.
 * Call from the main thread.
 */
class Voice(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.let { t -> t.language = speechLocale(t) }
        }
    }

    /** English, or Filipino when the answer language asks for it and the phone has that voice. */
    private fun speechLocale(t: TextToSpeech): Locale {
        val lang = context.tuc.settings.language.lowercase()
        val fil = Locale("fil", "PH")
        if (("filipino" in lang || "tagalog" in lang) && t.isLanguageAvailable(fil) >= 0) return fil
        return if (t.isLanguageAvailable(Locale.US) >= 0) Locale.US else Locale.getDefault()
    }

    /** Listen once; [onText] gets the best guess, [onError] a short reason. */
    fun listen(onPartial: (String) -> Unit = {}, onError: (String) -> Unit = {}, onText: (String) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { onError("This phone has no speech recognizer."); return }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onText) ?: onError("I did not hear you.")
                }
                override fun onPartialResults(partial: Bundle) {
                    partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
                }
                override fun onError(error: Int) = onError("I did not hear you (code $error).")
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fil-PH")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fil-PH")
                putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf("en-US", "en-PH"))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
            })
        }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val pending = mutableMapOf<String, () -> Unit>()
    private var counter = 0

    /** Speaks [s]; [onDone] runs on the main thread when it has been said (or at once if it cannot be). */
    fun say(s: String, onDone: (() -> Unit)? = null) {
        val t = tts
        if (!ttsReady || t == null || s.isBlank()) { onDone?.let { main.post(it) }; return }
        val id = "tuc${counter++}"
        if (onDone != null) synchronized(pending) { pending[id] = onDone }
        t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) = finish(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        })
        if (t.speak(s, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) finish(id)
        // A TTS engine that never reports back must not leave TUC deaf: give up waiting after a while.
        main.postDelayed({ finish(id) }, 1500L + s.length * 90L)
    }

    private fun finish(id: String?) {
        val cb = synchronized(pending) { pending.remove(id ?: return) } ?: return
        main.post(cb)
    }

    /** TUC is talking right now. */
    val speaking: Boolean get() = runCatching { tts?.isSpeaking == true }.getOrDefault(false)

    /** Stops talking only (the wake name heard while TUC speaks means "listen to me"). */
    fun hush() { runCatching { tts?.stop() } }

    fun stop() { tts?.stop(); recognizer?.cancel() }

    fun release() { recognizer?.destroy(); tts?.shutdown(); recognizer = null; tts = null }
}

package com.tuc6.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Ears and mouth, on the phone's own engines (AndroMate used termux-speech-to-text and
 * termux-tts-speak; this is the same pair as Android APIs). Filipino first, English understood.
 * Call from the main thread.
 */
class Voice(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            val fil = Locale("fil", "PH")
            if (ttsReady) tts?.let { t -> t.language = if (t.isLanguageAvailable(fil) >= 0) fil else Locale.getDefault() }
        }
    }

    /** Listen once; [onText] gets the best guess, [onError] a short reason. */
    fun listen(onPartial: (String) -> Unit = {}, onError: (String) -> Unit = {}, onText: (String) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { onError("Walang speech recognizer sa phone na ito."); return }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onText) ?: onError("Hindi kita narinig.")
                }
                override fun onPartialResults(partial: Bundle) {
                    partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
                }
                override fun onError(error: Int) = onError("Hindi kita narinig (code $error).")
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
            })
        }
    }

    fun say(s: String) {
        if (ttsReady && s.isNotBlank()) tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "tuc")
    }

    fun stop() { tts?.stop(); recognizer?.cancel() }

    fun release() { recognizer?.destroy(); tts?.shutdown(); recognizer = null; tts = null }
}

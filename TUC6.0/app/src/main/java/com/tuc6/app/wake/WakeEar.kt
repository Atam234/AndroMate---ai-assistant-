package com.tuc6.app.wake

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.tuc6.app.tuc
import com.tuc6.app.voice.SmartEars
import com.tuc6.app.voice.HowSaid
import com.tuc6.core.agent.Wake
import com.tuc6.core.hear.Tape
import com.tuc6.core.wake.WakeSensitivity

/**
 * Listens for the wake word ("Jarvis") and hands over what follows. It lives inside the
 * accessibility service, which Android keeps running and lets use the microphone. While TUC is off
 * in Accessibility it lives in the app instead ([com.tuc6.app.chat.Jarvis]): whenever the chat is
 * open, and behind other apps for as long as [WakeService]'s notification is up.
 *
 * Three ears, the first that can run:
 * - Porcupine (Picovoice), when the user set an AccessKey and the name is one of its built-ins.
 * - TUC's own on-device ear ([KwsEar], sherpa-onnx): no key, no internet, always listening, and it
 *   lifts a quiet voice. The default.
 * - The phone's speech recognizer, only if the on-device ear cannot load on this phone. It restarts
 *   after every phrase, so it can miss a call made during the restart.
 *
 * Call everything on the main thread.
 */
class WakeEar(private val ctx: Context, private val callbacks: Callbacks) {
    interface Callbacks {
        /** The name was caught mid-sentence (light up). */
        fun onSpotted()
        /** It was not the name after all. */
        fun onLost()
        /** The name was heard; [command] is what followed it, "" for the name alone. The ear is paused. */
        fun onHeard(command: String)
        /** Is something going on that a "stop" without the name should end? Asked all the time, on any thread. */
        fun stoppable(): Boolean = false
        /** "Stop" was said while [stoppable]. The ear goes on listening. */
        fun onStop() {}
    }

    var name = "Jarvis"
    var accessKey = ""
    var sensitivity = WakeSensitivity.HIGH
    var whispers = true
    private var learned: Learned? = null
    var lastHeard = ""; private set
    /** When the name was last heard (SystemClock.elapsedRealtime), 0 = never. */
    var heardAt = 0L; private set
    private var ownError = ""
    val lastError: String get() = ownError.ifBlank { if (usingKws) kws.lastError.ifBlank { kws.note } else "" }
    val running: Boolean get() = on
    val engine: String get() = when {
        porcupine != null -> "Porcupine (with key)"
        usingKws -> "TUC's on-device ear (no key, offline)"
        else -> "the phone's speech recognizer (needs internet)"
    }
    /** How far your voice rises above the room, 0..1, or -1 when this ear cannot tell. */
    val level: Float get() = if (usingKws && kws.running) kws.level else -1f
    /** Someone whispers right now. */
    val whisper: Boolean get() = usingKws && kws.running && kws.whisper

    private val main = Handler(Looper.getMainLooper())
    private val kws: KwsEar = KwsEar(ctx, onName = ::named, stoppable = callbacks::stoppable, onStop = { if (on && !paused) callbacks.onStop() }, keepOpen = { !ctx.tuc.settings.wakeSayReply && SmartEars.usable(ctx) }, onBroken = ::kwsFailed)
    /** What is being said right after the name, until [takeTape] or the next pause or resume. */
    private var tape: Tape? = null
    /** Why the on-device ear cannot run here; null while it can. */
    private var kwsBroken: String? = null
    private val usingKws: Boolean get() = porcupine == null && kwsBroken == null && !(accessKey.isNotBlank() && builtIn(name) != null)
    private var porcupine: PorcupineManager? = null
    private var recognizer: SpeechRecognizer? = null
    private var on = false
    private var paused = false
    private var errorsInARow = 0
    private var englishOnly = false
    private var partialText = ""
    private var flagged = false

    /** Takes name, key and sensitivity from the settings, and listens if [listen]. */
    fun follow(s: com.tuc6.app.Settings, listen: Boolean) {
        val changed = name != s.wakeName || accessKey != s.picovoiceKey || sensitivity != s.wakeSensitivity || whispers != s.hearWhispers || learned != s.learned
        name = s.wakeName; accessKey = s.picovoiceKey; sensitivity = s.wakeSensitivity; whispers = s.hearWhispers; learned = s.learned
        if (!listen || changed) stop()
        if (listen) start()
    }

    fun start() { if (on) return; on = true; paused = false; listen() }

    fun stop() {
        on = false
        quiet()
        runCatching { porcupine?.delete() }; porcupine = null
        recognizer?.destroy(); recognizer = null
    }

    /** TUC is being turned off: also free the on-device model. */
    fun release() { stop(); kws.release() }

    /** Lets go of the microphone (TUC is listening for the order, or Live mode is on). */
    fun pause() { paused = true; quiet() }

    /** The recording of the order, when there is one: the microphone then stays with this ear. */
    fun takeTape(): Tape? = tape.also { tape = null }

    fun resume() { tape?.close(); tape = null; if (!on || !paused) return; paused = false; main.postDelayed({ if (on && !paused) listen() }, 300) }

    /** New name or key: start over with them. */
    fun restart() { if (on) { stop(); start() } }

    private fun quiet() {
        tape?.close(); tape = null
        runCatching { porcupine?.stop() }
        kws.stop()
        recognizer?.cancel()
        main.removeCallbacksAndMessages(null)
    }

    private fun kwsFailed(why: String) {
        kwsBroken = why
        ownError = "$why; using the speech recognizer for now"
        if (on && !paused && porcupine == null) recognize()
    }

    private var building = false

    private fun listen() {
        if (!on || paused) return
        val keyword = builtIn(name)
        if (accessKey.isBlank() || keyword == null) {
            ownError = kwsBroken?.let { "$it; using the speech recognizer for now" }.orEmpty()
            if (kwsBroken == null) kws.start(name, sensitivity, whispers, learned) else recognize()
            return
        }
        val pm = porcupine
        if (pm != null) {
            if (runCatching { pm.start() }.isSuccess) { ownError = ""; return }
            runCatching { pm.delete() }; porcupine = null
        }
        if (building) return
        building = true
        // Building checks the key over the network: never on the main thread.
        val key = accessKey
        val sens = sensitivity.porcupine
        Thread {
            val built = runCatching {
                PorcupineManager.Builder().setAccessKey(key).setKeyword(keyword).setSensitivity(sens)
                    .setErrorCallback { e -> main.post { ownError = "Porcupine: ${e.message}" } }
                    .build(ctx) { main.post { lastHeard = name; heard("") } }
            }
            main.post {
                building = false
                val m = built.getOrNull()
                if (m == null) {
                    Log.w(TAG, "porcupine", built.exceptionOrNull())
                    accessKey = "" // do not retry a bad key on every resume
                    listen() // TUC's own ear instead
                    ownError = "Picovoice key: ${built.exceptionOrNull()?.message?.take(120)} (using TUC's own ear for now)"
                } else if (!on || key != accessKey) runCatching { m.delete() }
                else { porcupine = m; listen() }
            }
        }.start()
    }

    // ---- the speech recognizer way ----------------------------------------------------------------

    private fun recognize() {
        if (!on || paused) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { ownError = "this phone has no speech recognizer"; return }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { recognizer = it; it.setRecognitionListener(ear) }
        partialText = ""; flagged = false
        runCatching {
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                // Not "prefer offline": most phones have no offline Filipino model, and then nothing is heard.
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (englishOnly) "en-US" else "fil-PH")
                putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf("en-US", "en-PH"))
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
            })
        }.onFailure { ownError = "speech recognizer: ${it.message}"; again(1000) }
    }

    /** The name alone and then quiet for a moment: answer now, do not wait for the final result. */
    private val nameOnly = Runnable {
        if (flagged && Wake.command(partialText, name)?.isBlank() == true) heard("")
    }

    private val ear = object : RecognitionListener {
        override fun onPartialResults(partial: Bundle) = safe {
            val text = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isBlank() || text == partialText) return@safe
            partialText = text
            val cmd = Wake.command(text, name) ?: return@safe
            if (!flagged) { flagged = true; callbacks.onSpotted() }
            main.removeCallbacks(nameOnly)
            if (cmd.isBlank()) main.postDelayed(nameOnly, NAME_ONLY_WAIT_MS)
        }
        override fun onResults(results: Bundle) = safe {
            main.removeCallbacks(nameOnly)
            val all = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            errorsInARow = 0
            all.firstOrNull()?.let { lastHeard = it }
            val cmd = all.firstNotNullOfOrNull { Wake.command(it, name) } ?: Wake.command(partialText, name)
            if (cmd != null) heard(cmd) else { if (flagged) callbacks.onLost(); again(40) }
        }
        override fun onError(error: Int) = safe {
            main.removeCallbacks(nameOnly)
            if (flagged) {
                // Said the name, then the recognizer gave up (e.g. a pause): still answer.
                if (Wake.command(partialText, name) != null) { heard(Wake.command(partialText, name).orEmpty()); return@safe }
                callbacks.onLost()
            }
            val normal = error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT
            if (normal) { errorsInARow = 0; again(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 300 else 40); return@safe }
            errorsInARow++
            ownError = "speech recognizer error $error" + when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> " (no microphone permission)"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> " (no internet)"
                12, 13 -> " (language not supported; using English only)"
                else -> ""
            }
            if (error == 12 || error == 13) englishOnly = true
            again(minOf(errorsInARow * 500L, 3000L))
        }
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun again(ms: Long) {
        recognizer?.cancel()
        main.removeCallbacksAndMessages(null)
        if (on && !paused) main.postDelayed(::recognize, ms)
    }

    private fun named(recording: Tape?) { lastHeard = name; heard("", recording, kws.whispered) }

    private fun heard(command: String, recording: Tape? = null, whispered: Boolean = false) {
        if (paused || !on) { recording?.close(); return }
        heardAt = android.os.SystemClock.elapsedRealtime()
        if (recording != null) { paused = true; tape = recording } else pause()
        HowSaid.said(whispered)
        callbacks.onHeard(command)
    }

    /** A bug in a callback must never take the whole app (and TUC's accessibility service) down. */
    private inline fun safe(block: () -> Unit) {
        try { block() } catch (t: Throwable) { Log.e(TAG, "wake", t); ownError = "error: ${t.message}"; again(1000) }
    }

    companion object {
        private const val TAG = "TUC-wake"
        /** How long the name may stand alone before TUC answers it. */
        private const val NAME_ONLY_WAIT_MS = 650L

        fun builtIn(name: String): Porcupine.BuiltInKeyword? =
            Porcupine.BuiltInKeyword.entries.firstOrNull { it.name.replace('_', ' ').equals(name.trim(), ignoreCase = true) }
    }
}

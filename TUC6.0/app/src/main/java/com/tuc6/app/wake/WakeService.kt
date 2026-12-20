package com.tuc6.app.wake

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.tuc6.app.MainActivity
import com.tuc6.app.R
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.tuc
import com.tuc6.core.agent.Wake

/**
 * Listens for the wake word ("Jarvis" by default) while the phone is in use, then hands what
 * follows to TUC. Two ears:
 *
 * - Porcupine (Picovoice), when a free Picovoice AccessKey is set: an on-device keyword spotter
 *   with "jarvis" built in. Light on battery, works offline, nothing leaves the phone until the
 *   word is heard.
 * - Otherwise the phone's speech recognizer in a loop, matching the word in what it hears. Works
 *   with no key, uses more battery, and some phones beep each time it restarts.
 *
 * A foreground service with a notification, as Android requires for a microphone in the background.
 */
class WakeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var porcupine: PorcupineManager? = null
    private var recognizer: SpeechRecognizer? = null
    private var paused = false
    private var errorsInARow = 0
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startForeground(NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        listen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { tuc.settings.wakeOn = false; stopSelf() }
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        if (instance === this) instance = null
        quiet()
        porcupine?.delete(); porcupine = null
        super.onDestroy()
    }

    /** Lets go of the microphone (TUC is listening for the command, or Live mode is on). */
    fun pause() { paused = true; quiet() }

    fun resume() { if (!paused) return; paused = false; main.postDelayed({ if (!paused) listen() }, 400) }

    private fun quiet() {
        runCatching { porcupine?.stop() }
        recognizer?.destroy(); recognizer = null
        main.removeCallbacksAndMessages(null)
    }

    private fun listen() {
        if (stopped || paused) return
        val key = tuc.settings.picovoiceKey
        val keyword = builtIn(tuc.settings.wakeName)
        if (key.isNotBlank() && keyword != null) {
            val pm = porcupine ?: runCatching {
                PorcupineManager.Builder().setAccessKey(key).setKeyword(keyword).setSensitivity(0.6f)
                    .setErrorCallback { e -> Log.w(TAG, "porcupine", e) }
                    .build(this) { main.post { heard("") } }
            }.onFailure { Log.w(TAG, "porcupine unavailable, using the speech recognizer", it) }.getOrNull()
            if (pm != null) { porcupine = pm; runCatching { pm.start() }.onSuccess { return } }
        }
        recognizeLoop()
    }

    /** Partial text of the current listen, in case the final result drops the name. */
    private var partialText = ""
    private var flagged = false

    /**
     * The recognizer way: one recognizer, kept and restarted after every result (making a new one
     * each time is slow and makes some phones fail with "client" errors). The name is spotted in
     * the partial results already, so the orb reacts while you are still talking.
     */
    private fun recognizeLoop() {
        if (stopped || paused) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { lastError = "walang speech recognizer sa phone na ito"; return }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also { recognizer = it; it.setRecognitionListener(ear) }
        partialText = ""; flagged = false
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Not "prefer offline": most phones have no offline Filipino model, and then nothing is heard.
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (englishOnly) "en-US" else "fil-PH")
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf("en-US", "en-PH"))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // End the utterance soon after you stop talking (engines that honour these answer faster).
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
        })
    }

    private val ear = object : RecognitionListener {
        override fun onResults(results: Bundle) {
            val all = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            errorsInARow = 0
            all.firstOrNull()?.let { lastHeard = it }
            val name = tuc.settings.wakeName
            val cmd = all.firstNotNullOfOrNull { Wake.command(it, name) } ?: Wake.command(partialText, name)
            if (cmd != null) heard(cmd) else { if (flagged) TucAccessibilityService.instance?.onWakeLost(); again(60) }
        }
        override fun onPartialResults(partial: Bundle) {
            val text = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isBlank()) return
            partialText = text
            if (!flagged && Wake.command(text, tuc.settings.wakeName) != null) {
                flagged = true
                TucAccessibilityService.instance?.onWakeHeard()
            }
        }
        override fun onError(error: Int) {
            if (flagged) TucAccessibilityService.instance?.onWakeLost()
            // Silence and "nothing matched" are normal between words: listen again at once.
            val normal = error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT
            if (normal) { errorsInARow = 0; again(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 400 else 60); return }
            errorsInARow++
            lastError = "speech recognizer error $error" + when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> " (walang pahintulot sa mikropono)"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> " (walang internet)"
                12, 13 -> " (hindi suportado ang wika; English na lang)"
                else -> ""
            }
            if (error == 12 || error == 13) englishOnly = true
            // Real problems back off a little, never more than 3 s, so the name is not missed for long.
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
        if (!paused && !stopped) main.postDelayed(::recognizeLoop, ms)
    }

    /** The wake word was heard; [command] is what came after it ("" = only the name). */
    private fun heard(command: String) {
        val tucService = TucAccessibilityService.instance
        if (tucService == null) { lastError = "narinig ang \"${tuc.settings.wakeName}\" pero naka-off si TUC sa Accessibility"; again(1000); return }
        lastError = ""
        pause()
        tucService.onWake(command) // calls resume() when it is done listening
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wake word", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("TUC ▸ nakikinig para sa \"${tuc.settings.wakeName}\"")
            .setContentText("Sabihin: \"${tuc.settings.wakeName}, buksan ang YouTube\"")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Patayin", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "TUC-wake"
        private const val CHANNEL = "tuc_wake"
        private const val NOTE_ID = 6
        private const val ACTION_STOP = "com.tuc6.app.wake.STOP"

        @Volatile var instance: WakeService? = null
            private set

        /** What the ear last understood and its last problem, shown in the app to see why it does not answer. */
        @Volatile var lastHeard = ""
        @Volatile var lastError = ""
        @Volatile private var englishOnly = false

        /** Which ear is on. */
        val engine: String get() = if (instance?.porcupine != null) "Porcupine (on-device)" else "speech recognizer ng phone"

        /** Porcupine's built-in keyword for this name, if it has one. */
        fun builtIn(name: String): Porcupine.BuiltInKeyword? =
            Porcupine.BuiltInKeyword.entries.firstOrNull { it.name.replace('_', ' ').equals(name.trim(), ignoreCase = true) }

        /** Call from a visible screen: Android lets a microphone service start only then. */
        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, WakeService::class.java)) }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WakeService::class.java)) }
    }
}

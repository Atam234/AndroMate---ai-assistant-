package com.tuc6.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.tuc6.app.tuc
import com.tuc6.core.agent.Wake
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Tape
import com.tuc6.core.hear.Wav

/**
 * Hearing with Gemini: TUC records the order itself and Gemini writes down what was said. It knows
 * Tagalog, Taglish and app names far better than a phone's speech recognizer, a pause to breathe
 * does not cut you off, and a quiet voice is lifted first. Used only after the wake name or the
 * microphone button, and only while Gemini is signed in and there is internet; when it fails, the
 * phone's recognizer hears instead for a while. Main thread only.
 */
class SmartEars(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    /** One order being heard; a later one, or [drop], makes it stale. */
    private class Session(val tape: Tape, val onNothing: (String) -> Unit)
    private var session: Session? = null
    private val audio by lazy { ctx.getSystemService(AudioManager::class.java) }
    /** Music and videos go quiet while you speak, and go on afterwards. */
    private val quietPlease by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        ).build()
    }

    /**
     * [given]: a recording the wake ear already started. [onReady]: speak now (chime); not called
     * when you are already speaking. [onBroken]: this way of hearing does not work now.
     */
    fun listen(
        given: Tape?, afterMs: Long, onReady: () -> Unit, onPartial: (String) -> Unit, onLevel: (Float) -> Unit,
        onNothing: (String) -> Unit, onBroken: (String) -> Unit, onText: (String) -> Unit,
    ) {
        drop()
        val mine = Session(given ?: Tape(), onNothing).also { session = it }
        val tape = mine.tape
        fun current() = session === mine
        fun broken(why: String) { if (!current()) return; drop(); failed(); onBroken(why) }
        fun ready() { tape.ignore(CHIME_MS); onReady() }
        runCatching { audio.requestAudioFocus(quietPlease) }
        if (given != null) main.postDelayed({ if (current() && !tape.over && !tape.speaking) ready() }, BREATH_MS)
        else main.postDelayed({
            if (current()) Microphone.record(ctx, tape, onOpen = { main.post { if (current()) ready() } }, onFail = { why -> main.post { broken(why) } })
        }, afterMs)
        main.post(object : Runnable {
            override fun run() { if (!current() || tape.over) return; onLevel(tape.level); main.postDelayed(this, 80) }
        })
        tape.whenOver { pcm ->
            main.post {
                if (!current()) return@post
                release()
                if (pcm == null) { session = null; onNothing(NOTHING); return@post }
                onLevel(0f); onPartial("understanding you…")
                main.postDelayed({ broken("Gemini took too long to listen.") }, TOO_LONG_MS)
                Thread {
                    val names = Names.now()
                    val r = runCatching { ctx.tuc.brain().hear(Wav.of(pcm), names.apps) }
                    main.post {
                        if (!current()) return@post
                        r.onFailure { broken("Gemini could not listen just now.") }
                        r.onSuccess { said ->
                            session = null; fails = 0
                            // The recording can begin with the name itself; the name alone is not an order.
                            val order = Wake.command(said, ctx.tuc.settings.wakeName) ?: said
                            if (order.isBlank()) onNothing(NOTHING) else onText(Hearing.repair(order, names))
                        }
                    }
                }.start()
            }
        }
    }

    private fun release() { runCatching { audio.abandonAudioFocusRequest(quietPlease) } }

    /** Ends without telling anyone. */
    fun drop() { val s = session ?: return; session = null; s.tape.close(); release() }

    /** Ends as if nothing was said. */
    fun cancel() { val s = session ?: return; drop(); s.onNothing(NOTHING) }

    companion object {
        private const val NOTHING = "I did not hear you."
        /** The chime and its echo in the room. */
        private const val CHIME_MS = 350
        /** After the name: still speaking by now means the order follows in the same breath. */
        private const val BREATH_MS = 260L
        private const val TOO_LONG_MS = 12_000L
        private const val REST_MS = 2 * 60_000L

        private var fails = 0
        @Volatile private var badUntil = 0L
        private fun failed() { badUntil = SystemClock.elapsedRealtime() + REST_MS * (1L shl minOf(fails++, 5)) }
        /** Forget earlier failures (signed in again, or a test starts). */
        fun forgive() { fails = 0; badUntil = 0L }

        /** Gemini can listen right now. Safe on any thread. */
        fun usable(ctx: Context): Boolean {
            val s = ctx.tuc.settings
            return s.smartEars && s.geminiReady && SystemClock.elapsedRealtime() >= badUntil && online(ctx) &&
                ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }

        private fun online(ctx: Context): Boolean = runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val net = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != false
        }.getOrDefault(true)
    }
}

/** The phone's microphone, recording one order into a [Tape] on a thread of its own. */
internal object Microphone {
    private const val CHUNK = Endpointer.RATE / 25 // 40 ms

    @SuppressLint("MissingPermission") // checked by SmartEars.usable
    fun record(ctx: Context, tape: Tape, onOpen: () -> Unit, onFail: (String) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { onFail("The microphone is not allowed yet."); return }
        Thread({
            val min = AudioRecord.getMinBufferSize(Endpointer.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Endpointer.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2 * 8))
            }.getOrNull()
            try {
                if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { onFail("The microphone did not open."); return@Thread }
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { onFail("Another app is using the microphone."); return@Thread }
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                val pcm = ShortArray(CHUNK)
                var open = false
                while (!tape.over) {
                    val n = rec.read(pcm, 0, CHUNK)
                    if (n < 0) { onFail("The microphone stopped."); return@Thread }
                    if (n == 0) continue
                    if (!open) { open = true; onOpen() }
                    if (!tape.add(pcm, n)) break
                }
            } catch (e: RuntimeException) {
                onFail("The microphone stopped: ${e.message}")
            } finally {
                runCatching { rec?.stop() }; rec?.release()
            }
        }, "tuc-order").apply { isDaemon = true }.start()
    }
}

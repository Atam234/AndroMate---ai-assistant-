package com.tuc6.app.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.tuc6.core.hear.Hush
import com.tuc6.core.hear.NoiseFloor
import com.tuc6.core.hear.SpeechBand
import com.tuc6.core.live.EchoGate
import com.tuc6.core.live.LiveWire
import com.tuc6.core.live.VoiceSense
import com.tuc6.core.wake.Agc
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * The microphone for a live talk: 16 kHz mono in pieces of 40 ms, so Gemini hears you almost as you
 * speak. TUC's own voice is kept out ([EchoGate], on top of the phone's echo canceller) and a quiet
 * voice is lifted. [playing]: TUC's voice sounds now.
 */
class LiveMic(
    /** Whispers count: the phone's noise suppressor, which takes breath for noise, stays off. */
    private val whispers: Boolean,
    private val playing: () -> Boolean,
    private val onSound: (ShortArray) -> Unit,
    /** Someone starts to speak; over TUC's own voice, or not. */
    private val onVoice: (over: Boolean) -> Unit,
    private val onLost: (String) -> Unit,
) {
    @Volatile private var running = false
    private val sense = VoiceSense()
    val speaking: Boolean get() = sense.speaking
    private val hush = Hush()
    /** You whisper, so that the answer should be soft too. */
    val soft: Boolean get() = hush.soft

    fun start() { running = true; thread(name = "tuc-live-mic", isDaemon = true) { listen() } }
    fun stop() { running = false }

    private fun listen() {
        var opened = 0
        // The name ear needs a moment to let the microphone go, and another app may take it for a while.
        while (running && opened < MOST_OPENS) {
            opened++
            if (record()) return
            Thread.sleep(400)
        }
        if (running) onLost("The microphone did not open. Another app may be using it.")
    }

    /** Listens until [stop] (true) or until the microphone is lost. */
    @SuppressLint("MissingPermission") // LiveTalk checks RECORD_AUDIO first
    private fun record(): Boolean {
        val min = AudioRecord.getMinBufferSize(LiveWire.RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, LiveWire.RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, PIECE * 2 * 8))
        }.getOrNull() ?: return false
        try {
            if (rec.state != AudioRecord.STATE_INITIALIZED) return false
            runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true }
            runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.enabled = !whispers }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) return false
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val gate = EchoGate()
            val agc = Agc(maxGain = LEAST_LIFT)
            val band = SpeechBand()
            val held = ArrayDeque<ShortArray>()
            val buf = ShortArray(PIECE)
            while (running) {
                val n = rec.read(buf, 0, PIECE)
                if (n < 0) return false
                if (n == 0) continue
                val pcm = buf.copyOf(n)
                val db = band.loudness(pcm, 0, n)
                val mine = playing()
                val pass = gate.passes(db, mine)
                if (sense.starts(if (pass) db else NoiseFloor.SILENCE_DB)) onVoice(mine)
                if (!mine) hush.add(pcm, n, sense.speaking, db, sense.room)
                if (whispers) agc.maxGain = Agc.liftFor(sense.room, LEAST_LIFT)
                if (pass) {
                    while (held.isNotEmpty()) onSound(lift(held.removeFirst(), agc)) // how your word began, before the gate was sure
                    onSound(lift(pcm, agc))
                } else {
                    held += pcm
                    while (held.size > HELD) held.removeFirst()
                    onSound(ShortArray(n)) // time goes on, in silence
                }
                if (!mine) held.clear()
            }
            return true
        } catch (_: RuntimeException) {
            return !running
        } finally {
            runCatching { rec.stop() }; rec.release()
        }
    }

    private fun lift(pcm: ShortArray, agc: Agc): ShortArray {
        val f = FloatArray(pcm.size) { pcm[it] / 32768f }
        agc.process(f)
        return ShortArray(pcm.size) { (f[it] * 32767f).toInt().toShort() }
    }

    private companion object {
        const val PIECE = LiveWire.RATE_IN / 25 // 40 ms
        const val HELD = 5
        const val LEAST_LIFT = 8f
        const val MOST_OPENS = 8
    }
}

/**
 * The voice of a live talk: 24 kHz mono, played on a thread of its own, so nothing else ever waits
 * for it. [flush] silences it at once: you spoke over it.
 */
class LiveSpeaker {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    @Volatile private var turn = 0
    /** When everything handed in so far will have been said, in milliseconds. */
    @Volatile private var until = 0L
    private var track: AudioTrack? = null

    /** The voice sounds now, or did a moment ago (the room still rings). */
    val sounding: Boolean get() = now() < until + TAIL_MS

    fun start() {
        val min = AudioTrack.getMinBufferSize(LiveWire.RATE_OUT, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(LiveWire.RATE_OUT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(min, LiveWire.RATE_OUT * 2 / 5)) // 200 ms
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build().also { it.play() }
        }.getOrNull() ?: return
        track = t
        running = true
        thread(name = "tuc-live-voice", isDaemon = true) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            while (running) {
                val pcm = queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                val mine = turn
                var at = 0
                while (running && mine == turn && at < pcm.size) {
                    val n = runCatching { t.write(pcm, at, minOf(SLICE, pcm.size - at)) }.getOrDefault(-1)
                    if (n <= 0) break
                    at += n
                }
            }
            runCatching { t.stop() }; t.release()
        }
    }

    fun play(pcm: ByteArray) {
        if (!running) return
        until = maxOf(until, now()) + pcm.size * 1000L / (LiveWire.RATE_OUT * 2)
        queue += pcm
    }

    /** Quieter while it is not yet sure that you are talking to it. */
    fun duck() { ducked = true; volume() }
    /** It was nothing: at full voice again. */
    fun unduck() { if (ducked) { ducked = false; volume() } }
    /** Soft while you whisper. */
    fun softly(on: Boolean) { if (soft != on) { soft = on; volume() } }
    @Volatile private var ducked = false
    @Volatile private var soft = false
    private fun volume() { runCatching { track?.setVolume((if (soft) 0.4f else 1f) * (if (ducked) 0.25f else 1f)) } }

    fun flush() {
        turn++
        queue.clear(); unduck()
        until = minOf(until, now())
        track?.let { t -> runCatching { t.pause(); t.flush(); t.play() } }
    }

    fun stop() { running = false; queue.clear(); track = null }

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val SLICE = LiveWire.RATE_OUT * 2 / 25 // 40 ms
        const val TAIL_MS = 180L
    }
}

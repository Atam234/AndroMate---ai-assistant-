package com.tuc6.app.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlin.concurrent.thread
import kotlin.math.sqrt

/** 16 kHz mono PCM in, 24 kHz mono PCM out: the Gemini Live formats (gemini-live-cam, LiveLens). */
class AudioIO {
    @Volatile private var running = false
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null

    /** True while the user is speaking (simple energy gate), for the frame pacer. */
    @Volatile var speaking = false
        private set

    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO
    fun start(onChunk: (ByteArray) -> Unit) {
        val inMin = AudioRecord.getMinBufferSize(IN_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, IN_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(inMin, CHUNK * 4))
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true
        record = rec
        val outMin = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(OUT_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(outMin, OUT_RATE))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().also { it.play() }
        running = true
        rec.startRecording()
        thread(name = "tuc-mic") {
            val buf = ByteArray(CHUNK)
            var quietChunks = 0
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val loud = rms(buf, n) > 900
                quietChunks = if (loud) 0 else quietChunks + 1
                speaking = quietChunks < 15
                onChunk(buf.copyOf(n))
            }
        }
    }

    fun play(pcm24k: ByteArray) { track?.write(pcm24k, 0, pcm24k.size) }

    /** The user spoke over the model: drop what is still queued. */
    fun flushPlayback() { track?.let { it.pause(); it.flush(); it.play() } }

    fun stop() {
        running = false
        record?.run { runCatching { stop() }; release() }
        track?.run { runCatching { stop() }; release() }
        record = null; track = null
    }

    private fun rms(b: ByteArray, n: Int): Double {
        var sum = 0.0
        var i = 0
        while (i + 1 < n) { val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xff)).toShort().toDouble(); sum += s * s; i += 2 }
        return sqrt(sum / maxOf(1, n / 2))
    }

    companion object {
        const val IN_RATE = 16_000
        const val OUT_RATE = 24_000
        const val CHUNK = 3200 // 100 ms
    }
}

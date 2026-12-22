package com.tuc6.app.wake

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * TUC's "ting": two short rising notes, played the instant the wake name is heard, so you know you
 * can speak. About 0.15 s, much quicker than a spoken "Yes?". Generated here (no sound file).
 */
class Chime {
    private val pcm: ShortArray = render()
    private var track: AudioTrack? = null

    /** [volume]: 0..1, less when you whispered. */
    fun play(volume: Float = 1f) {
        runCatching {
            val t = track ?: AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build().also { it.write(pcm, 0, pcm.size); track = it }
            t.stop()
            t.reloadStaticData()
            t.setVolume(volume)
            t.play()
        }
    }

    fun release() { runCatching { track?.release() }; track = null }

    private fun render(): ShortArray {
        val notes = listOf(1046.5 to 0.06, 1568.0 to 0.09) // C6 then G6
        val out = ArrayList<Short>()
        for ((hz, seconds) in notes) {
            val n = (RATE * seconds).toInt()
            for (i in 0 until n) {
                // Short fade in and out on each note, so it does not click.
                val fade = min(1.0, min(i, n - i) / (RATE * 0.006))
                out.add((sin(2 * PI * hz * i / RATE) * fade * 0.35 * Short.MAX_VALUE).toInt().toShort())
            }
        }
        return out.toShortArray()
    }

    companion object { private const val RATE = 22050 }
}

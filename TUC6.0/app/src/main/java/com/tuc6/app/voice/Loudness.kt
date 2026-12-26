package com.tuc6.app.voice

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.tuc6.app.tuc

/**
 * "Lagi mong lakasan ang boses mo": his voice is lifted above what was recorded, and a volume that is
 * low goes up while he speaks and back down after. Nothing here happens unless it was asked for.
 */
internal class Loudness(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var session = 0
    private var lift: LoudnessEnhancer? = null
    /** The volume before, and the one it was set to. */
    private var volume: Pair<Int, Int>? = null

    /** What the speech engine is told with the next sentence; null for nothing. */
    fun up(): Bundle? {
        if (!context.tuc.settings.loudVoice || audio == null) { free(); return null }
        // Not over music: that would get louder too.
        if (volume == null && !audio.isMusicActive) runCatching {
            val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val want = (audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * LEAST).toInt()
            if (now in 1 until want) { audio.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0); volume = now to want }
        }
        if (session == 0) session = audio.generateAudioSessionId()
        if (session <= 0) return null
        if (lift == null) lift = runCatching { LoudnessEnhancer(session).apply { setTargetGain(GAIN_MB); enabled = true } }.getOrNull()
        return Bundle().apply { putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, session) }
    }

    /** A sentence has ended; when no other follows the volume is as it was, unless you changed it meanwhile. */
    fun down(speaking: () -> Boolean) {
        if (volume == null) return
        main.postDelayed({ if (!speaking()) restore() }, PAUSE_MS)
    }

    private fun restore() {
        val (before, set) = volume ?: return
        volume = null
        runCatching { if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == set) audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
    }

    private fun free() { lift?.let { runCatching { it.release() } }; lift = null }
    fun release() { restore(); free() }

    private companion object {
        /** At least this much of the full volume while he speaks. */
        const val LEAST = 0.7f
        /** Eight decibels. */
        const val GAIN_MB = 800
        const val PAUSE_MS = 400L
    }
}

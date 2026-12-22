package com.tuc6.app.voice

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/** Sorts out the speech engine's voice list. */
object VoicePick {
    /**
     * The Filipino voices that can speak now. Those on the phone come first (they start at once and
     * need no internet), then the better ones. Google lists most people twice, "-local" and
     * "-network", and once more as "-language": each is offered once.
     */
    fun filipino(all: Collection<Voice>): List<Voice> {
        val usable = all.filter { it.locale.language in setOf("fil", "tl") && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality }.thenBy { it.name })
        val people = usable.filterNot { it.name.endsWith("-language") }.distinctBy { it.name.removeSuffix("-local").removeSuffix("-network") }
        return people.ifEmpty { usable }
    }
}

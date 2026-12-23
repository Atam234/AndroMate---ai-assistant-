package com.tuc6.app

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.voice.Voice
import com.tuc6.app.voice.VoicePick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

/** Which of the phone's voices says what (the engine is Robolectric's stand-in: no sound is made). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeakingVoiceTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val fil = Locale("fil", "PH")

    private fun person(name: String, locale: Locale = fil, online: Boolean = false, quality: Int = 400, features: Set<String> = emptySet()) =
        android.speech.tts.Voice(name, locale, quality, 200, online, features)

    @Before fun reset() { ShadowTextToSpeech.reset(); ShadowTextToSpeech.addLanguageAvailability(Locale.US) }
    @After fun clean() = ShadowTextToSpeech.reset()

    private fun engine() = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())

    private fun speaker(): Voice = Voice(ctx).also {
        if (ctx.tuc.settings.languageAuto) ctx.tuc.settings.language = "English"
        engine().onInitListener.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()
        assertTrue(it.ready)
    }

    @Test fun aFilipinoVoiceReadsTagalogAndAnEnglishOneEnglish() {
        ShadowTextToSpeech.addLanguageAvailability(fil)
        ShadowTextToSpeech.addVoice(person("fil-ph-x-fie-local"))
        val v = speaker()
        v.say("Here is Google.")
        assertEquals(Locale.US, engine().currentLanguage)
        assertEquals("en", engine().currentVoice.locale.language)
        v.say("\u26a1 Nasa Settings po ang Wi-Fi.")
        assertEquals("fil-ph-x-fie-local", engine().currentVoice.name)
        assertEquals("Nasa Settings po ang Wi-Fi.", engine().lastSpokenText)
    }

    @Test fun theChosenVoiceIsUsedAndOneVoiceSaysTheWholeAnswer() {
        ShadowTextToSpeech.addLanguageAvailability(fil)
        ShadowTextToSpeech.addVoice(person("fil-ph-x-fic-local")); ShadowTextToSpeech.addVoice(person("fil-ph-x-fie-local"))
        val v = speaker()
        ctx.tuc.settings.filipinoVoice = "fil-ph-x-fie-local"
        v.say("Opo, nandito po ako.")
        assertEquals("fil-ph-x-fie-local", engine().currentVoice.name)
        v.say("Bluetooth is on.", add = true)
        assertEquals(null, engine().currentLanguage) // never went back to English in the middle of the answer
        v.say("The battery is full.")
        assertEquals(Locale.US, engine().currentLanguage)
    }

    @Test fun withFilipinoAnswersTheShortEnglishRepliesKeepTheSameVoice() {
        ShadowTextToSpeech.addVoice(person("fil-ph-x-fic-local"))
        ctx.tuc.settings.language = "Filipino"
        speaker().say("Yes?")
        assertEquals("fil-ph-x-fic-local", engine().currentVoice.name)
    }

    @Test fun aVoiceDownloadedWhileTheAppIsOpenIsFound() {
        val v = speaker()
        assertEquals(0, v.filipinoVoices.size)
        v.say("Magandang araw po.") // nothing better than English yet, but it is said
        assertEquals("Magandang araw po.", engine().lastSpokenText)
        ShadowTextToSpeech.addVoice(person("fil-ph-x-fic-local"))
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        v.refresh()
        assertEquals(listOf("fil-ph-x-fic-local"), v.filipinoVoices.map { it.name })
    }

    @Test fun anOnlineVoiceWithoutInternetHandsOverToTheOneOnThePhoneOnce() {
        ShadowTextToSpeech.addVoice(person("fil-ph-x-fic-network", online = true)); ShadowTextToSpeech.addVoice(person("fil-ph-x-fie-local"))
        ctx.tuc.settings.filipinoVoice = "fil-ph-x-fic-network"
        val v = speaker()
        var done = 0
        v.say("Magandang araw po.") { done++ }
        assertEquals("fil-ph-x-fic-network", engine().currentVoice.name)
        @Suppress("DEPRECATION") engine().utteranceProgressListener.onError("tuc0")
        ShadowLooper.runUiThreadTasks()
        assertEquals("fil-ph-x-fie-local", engine().currentVoice.name)
        assertEquals(2, engine().spokenTextList.size)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals(1, done)
        assertEquals(2, engine().spokenTextList.size)
    }

    @Test fun eachPersonIsOfferedOnceAndPhoneVoicesComeFirst() {
        val list = VoicePick.filipino(listOf(
            person("fil-ph-x-fid-network", online = true, quality = 500), person("fil-ph-x-fic-network", online = true), person("fil-ph-x-fic-local"),
            person("fil-PH-language"), person("en-us-x-iob-local", Locale.US),
            person("fil-ph-x-fie-local", features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)),
        ))
        assertEquals(listOf("fil-ph-x-fic-local", "fil-ph-x-fid-network"), list.map { it.name })
    }
}

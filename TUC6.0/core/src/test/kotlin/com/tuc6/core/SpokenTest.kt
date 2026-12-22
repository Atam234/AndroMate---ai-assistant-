package com.tuc6.core

import com.tuc6.core.agent.Spoken
import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenTest {
    @Test fun tagalogAndTaglishGoToTheFilipinoVoice() {
        for (t in listOf(
            "Magandang araw po! Ano po ang maipaglilingkod ko?", "Mabuti naman ako, salamat.", "Kumusta!", "Opo.",
            "Nasa Settings ang Wi-Fi, i-tap mo lang ang switch.", "Naka-on na ang flashlight.", "Nagbukas ako ng YouTube.",
            "Pwede mong i-download ang app sa Play Store.",
        )) assertEquals(true, Spoken.filipino(t), t)
    }

    @Test fun englishStaysEnglish() {
        for (t in listOf("Here is Google.", "The flashlight is on.", "I am well, thank you! What can I do for you?", "Yes?", "On it.", "Calling Mama. Is that right?"))
            assertEquals(false, Spoken.filipino(t), t)
        assertEquals(null, Spoken.filipino("Bluetooth"))
        assertEquals(null, Spoken.filipino("7:30"))
    }

    @Test fun theAnswerLanguageIsUnderstoodHoweverItIsTyped() {
        for (l in listOf("Filipino", "tagalog", "Taglish", "Filipino (Tagalog)")) assertEquals(true, Spoken.wantsFilipino(l), l)
        assertEquals(false, Spoken.wantsFilipino("English"))
    }

    @Test fun signsAreNotReadAloud() {
        assertEquals("Dark mode: on.", Spoken.readable("⚡ Dark mode: on."))
        assertEquals("Really restart the phone?", Spoken.readable("⚠️ Really restart the phone?"))
        assertEquals("31°C, 50% + tax", Spoken.readable("31°C, 50% + tax"))
    }
}

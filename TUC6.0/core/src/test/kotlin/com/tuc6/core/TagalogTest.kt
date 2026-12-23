package com.tuc6.core

import com.tuc6.core.agent.Spoken
import com.tuc6.core.agent.Tagalog
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.llm.LlmException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TagalogTest {
    @Test fun hisOwnSentencesInTagalog() {
        for ((en, tl) in listOf(
            "Yes?" to "Opo?", "⚡ Opened YouTube." to "⚡ Binuksan ko na ang YouTube.", "⚡ Wi-Fi: on." to "⚡ Naka-on na ang Wi-Fi.", "Battery at 82%, charging." to "Nasa 82% ang battery, nagcha-charge.",
            "It is 4:05 PM." to "4:05 PM na.", "Today is Wednesday, December 23, 2026." to "Ngayon ay Miyerkules, Disyembre 23, 2026.",
            "Stopped scrolling down without stopping." to "Itinigil ko na ang tuloy-tuloy na pag-scroll pababa.", "Stopped carrying out the order \"open YouTube\"." to "Itinigil ko na ang paggawa ng utos na \"open YouTube\".",
            "⚡ Now scrolling up without stopping." to "⚡ Sige, pag-scroll pataas na.", "I scrolled down to the end and did not find \"Ana\"." to "Nag-scroll ako pababa hanggang dulo pero hindi ko nakita ang \"Ana\".",
            // Two sentences, a sign before, and lines that are not his own stay.
            "Flashlight on. Volume: 40%." to "Naka-on na ang flashlight. Volume: 40%.", "⚠ Confirm: tap \"Send\"" to "⚠ Kumpirmahin: pipindutin ang \"Send\"",
            "2 notifications:\n1. Messenger: Ana — Nasaan ka na?" to "2 na notification:\n1. Messenger: Ana — Nasaan ka na?",
            "Magandang umaga! Kumusta?" to "Magandang umaga! Kumusta?", "" to "", "Costs $5. \\o/" to "Costs $5. \\o/", "Opened A\$B." to "Binuksan ko na ang A\$B.",
            "I did not hear you. Call again: \"Jarvis\"." to "Hindi ko po kayo narinig. Tawagin ulit ako: \"Jarvis\".",
        )) assertEquals(tl, Tagalog.of(en), en)
    }

    @Test fun whichLanguageThePersonSpeaks() {
        for (t in listOf("i-on ang flashlight", "kumusta?", "Mag research ka nga sa google ng mga balitang AI", "mag-scroll", "i-off", "scroll pataas", "buksan ang YouTube", "open mo ang camera", "ituro ang the green trashcan"))
            assertEquals(true, Spoken.speaks(t), t)
        for (t in listOf("how are you today, my friend?", "what is the weather going to be like this week")) assertEquals(false, Spoken.speaks(t), t)
        for (t in listOf("open YouTube", "scroll up", "stop", "flashlight on", "turn on the flashlight", "", "Messenger")) assertEquals(null, Spoken.speaks(t), t)
    }

    @Test fun theWholeBookWorks() {
        for (s in Tagalog.examples()) {
            val t = Tagalog.of(s)
            assertTrue('{' !in t, "$s -> $t")
            if (!Regex("Volume|\\d+ notification:").containsMatchIn(s)) assertNotEquals(s, t)
            assertTrue(Spoken.filipino(t) != false || t.length < 40, "sounds English: $t")
        }
    }

    @Test fun troubleIsToldInTagalogToo() {
        for (e in listOf(LlmException("x", 429), LlmException("x", 401), LlmException("x", 503), java.net.UnknownHostException(), java.net.SocketTimeoutException(), LlmException("the request was blocked", 200))) {
            val t = Tagalog.of("⚠ " + LlmErrors.friendly(e))
            assertEquals(true, Spoken.filipino(t), t)
        }
    }
}

package com.tuc6.core

import com.tuc6.core.agent.Coming
import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Now
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Sound.How
import com.tuc6.core.hear.TwoEars
import com.tuc6.core.hear.TwoEars.Ear
import com.tuc6.core.hear.TwoEars.Verdict
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Two listeners, Gemini's live line and the phone's own ear, and what is done with what they wrote. */
class TwoEarsTest {
    private val names = Hearing.Names(listOf("Facebook", "YouTube", "Loklok", "Play Store"))
    private fun judge(line: String?, phone: String?, how: How = How.VOICE) = TwoEars.judge(
        line, phone, how, clear = { QuickCommand.parse(Hearing.repair(it, names, how)) != null }, sound = { !Hearing.doubtful(it, names) && !Hearing.unsure(it, names, how) },
    )

    @Test fun aVoiceTheLineUnderstoodWaitsForNobody() {
        assertEquals(Verdict.Go("buksan ang YouTube", Ear.LINE), judge("buksan ang YouTube", null))
        assertEquals(Verdict.Go("kumusta ang panahon sa Baguio", Ear.LINE), judge("kumusta ang panahon sa Baguio", null))
        assertEquals(Verdict.Go("i-on ang flashlight", Ear.LINE, both = true), judge("i-on ang flashlight", "ion ang flaslayt"))
    }

    @Test fun anOrderThePhoneKnowsIsDoneByWhoeverHasItFirst() {
        assertEquals(Verdict.Go("i-on ang flashlight", Ear.PHONE), judge(null, "i-on ang flashlight"))
        assertEquals(Verdict.Go("scroll up", Ear.LINE), judge("scroll up", null, How.WHISPER))
        // Alone, its words for anything else are too rough: the line is waited for.
        assertEquals(Verdict.Wait, judge(null, "ano ang kapital ng hapon"))
        assertEquals(Verdict.Wait, judge(null, null))
    }

    @Test fun aWhisperBothHeardTheSameIsNotThoughtAboutTwice() {
        assertEquals(Verdict.Wait, judge("ano ang kapital ng Hapon", null, How.WHISPER))
        assertEquals(Verdict.Go("ano ang kapital ng Hapon", Ear.LINE, both = true), judge("ano ang kapital ng Hapon", "ano ang kapital nang hapun", How.WHISPER))
        // They differ: the AI hears the sound, and is told what each of them wrote.
        assertEquals(Verdict.Listen("ano ang kapitbahay\" or \"anong kapal ng papel"), judge("ano ang kapitbahay", "anong kapal ng papel", How.WHISPER))
        // Without the phone's ear a whisper goes the way it went before.
        assertEquals(Verdict.Listen("ano ang kapital ng Hapon"), judge("ano ang kapital ng Hapon", "", How.WHISPER))
    }

    /** "Buksan ang loy" is heard once more before anyone is asked which app that is. */
    @Test fun aNameThatIsAlmostAnAppIsHeardAgain() {
        assertTrue(Hearing.unsure("buksan ang loy", names, How.WHISPER))
        assertEquals(Verdict.Wait, judge("buksan ang loy", null, How.WHISPER))
        assertEquals(Verdict.Listen("buksan ang loy"), judge("buksan ang loy", "", How.WHISPER))
        assertEquals(Verdict.Go("buksan ang YouTube", Ear.PHONE), judge("buksan ang loy", "buksan ang YouTube", How.WHISPER))
        // What is there, what TUC has itself, and what is no app at all are not held up.
        for (t in listOf("buksan ang YouTube", "buksan ang pesbuk", "buksan ang live", "buksan ang unang video", "buksan ang camera")) assertTrue(!Hearing.unsure(t, names), t)
    }

    @Test fun anAnswerIsNoOrder() {
        assertEquals(Verdict.Go("puksan layb", Ear.PHONE), judge("Oo, bubuksan ko ang Loklok", "puksan layb", How.WHISPER)) // "buksan ang live"
        assertEquals(Verdict.Listen("ano ang ulam"), judge("Oo, bubuksan ko ang Loklok", "ano ang ulam", How.WHISPER))
        assertEquals(Verdict.Go("buksan ang YouTube", Ear.PHONE), judge("Oo, bubuksan ko ang Loklok", "buksan ang YouTube"))
        assertEquals(Verdict.Listen(""), judge("", ""))
    }

    @Test fun aReplyIsShownWhileItIsStillWritten() {
        val c = Coming(); val seen = CopyOnWriteArrayList<String>(); var got: Mind.Reply? = null
        c.more("Tokyo")
        val t = thread { got = c.follow { seen += it } }
        while (seen.isEmpty()) Thread.sleep(5)
        c.more("Tokyo po."); while (seen.size < 2) Thread.sleep(5)
        c.end(Result.success(Mind.Reply.Say("Tokyo po."))); t.join(2_000)
        assertEquals(listOf("Tokyo", "Tokyo po."), seen.toList())
        assertEquals(Mind.Reply.Say("Tokyo po."), got)
        assertEquals(got, c.follow {}) // later on too
        assertFailsWith<IllegalStateException> { Coming().apply { end(Result.failure(IllegalStateException("no"))) }.follow {} }
    }

    /** The words come first and are acted on at once; the reply is not waited for. */
    @Test fun whatWasWhisperedIsKnownBeforeTheReplyIs() {
        val events = CopyOnWriteArrayList<String>()
        val http = object : HttpTransport {
            override fun post(url: String, headers: Map<String, String>, body: String) = error("must stream")
            override fun lines(url: String, headers: Map<String, String>, body: String, onLine: (String) -> Unit) {
                assertTrue("a whisper" in body)
                for (t in listOf("HEARD: ano ang ka", "pital ng Hapon", "\\n", "Tokyo ang ", "kapital.")) { events += "sent $t"; onLine("""data: {"candidates":[{"content":{"parts":[{"text":"$t"}]}}]}""") }
            }
        }
        val brain = TucBrain(LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "flash"), http))
        val r = brain.replyTo(ByteArray(8), "", Now(), "", How.WHISPER, onHeard = { events += "heard $it" }, onText = { events += "says $it" })
        assertEquals("ano ang kapital ng Hapon" to Mind.Reply.Say("Tokyo ang kapital."), r)
        assertEquals(listOf("heard ano ang kapital ng Hapon", "says Tokyo ang", "says Tokyo ang kapital."), events.filter { !it.startsWith("sent") })
        assertTrue(events.indexOf("heard ano ang kapital ng Hapon") < events.indexOf("sent Tokyo ang "))
    }
}

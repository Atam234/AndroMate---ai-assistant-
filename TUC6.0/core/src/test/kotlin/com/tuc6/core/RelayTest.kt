package com.tuc6.core

import com.tuc6.core.agent.Sentences
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.llm.LlmException
import com.tuc6.core.llm.ModelPool
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.Quota
import com.tuc6.core.llm.Relay
import com.tuc6.core.llm.Thinking
import com.tuc6.core.llm.VisionRequest
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import java.net.UnknownHostException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** One model used up, busy or silent must not stop Jarvis from answering. */
class RelayTest {
    private var now = Instant.parse("2026-12-22T02:08:00Z").toEpochMilli()
    private val pool = ModelPool { now }
    private val asked = CopyOnWriteArrayList<String>()
    private val question = VisionRequest("", "q", null, 0, 0, Thinking.MINIMAL)

    private fun modelOf(url: String) = url.substringAfterLast('/').substringBefore(':')
    private fun answer(t: String) = """{"candidates":[{"content":{"parts":[{"text":"$t"}]},"finishReason":"STOP"}]}"""
    private fun used(body: String) = LlmException("HTTP 429: You exceeded your current quota", 429, body)
    private val perDay = """{"error":{"code":429,"details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"20"}]},{"retryDelay":"11s"}]}}"""
    private val perMinute = """{"error":{"code":429,"details":[{"violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},{"retryDelay":"35.2s"}]}}"""

    /** [does]: what each model answers, or throws. */
    private fun client(vararg models: String, patienceMs: Long = 5_000, does: (String) -> String): LlmClient {
        val http = HttpTransport { url, _, _ -> val m = modelOf(url); asked += m; answer(does(m)) }
        return LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", models.first()), http, backups = models.drop(1), pool = pool, relay = Relay(patienceMs))
    }

    @Test fun aUsedUpModelHandsOverAndIsLeftAloneUntilItsLimitReturns() {
        val c = client("flash", "lite") { if (it == "flash") throw used(perMinute) else "from $it" }
        assertEquals("from lite", c.ask(question))
        assertEquals("from lite", c.ask(question))
        assertEquals(listOf("flash", "lite", "lite"), asked.toList()) // the second question skips flash
        now += 40_000
        c.ask(question)
        assertEquals("flash", asked[3]) // its minute is over: asked first again
    }

    @Test fun theDailyLimitRestsUntilMidnightPacific() {
        assertEquals(36_200, Quota.restMs(perMinute, now))
        assertEquals(24 * 3600_000L, Quota.restMs("Quota exceeded, limit: 0, model: gemini-3.8-pro", now))
        assertEquals(60_000, Quota.restMs("Quota exceeded, limit: 20", now))
        // 02:08 UTC is 18:08 in Los Angeles the day before: 5 h 52 min to midnight.
        assertEquals((5 * 60 + 52) * 60_000L, Quota.restMs(perDay, now))
    }

    @Test fun busyOrGoneMovesOnButABadKeyDoesNot() {
        assertEquals("from c", client("a", "b", "c") {
            when (it) { "a" -> throw LlmException("HTTP 503: overloaded", 503); "b" -> throw LlmException("HTTP 404: not found", 404); else -> "from $it" }
        }.ask(question))
        asked.clear()
        assertFailsWith<LlmException> { client("d", "e") { throw LlmException("HTTP 401: API key not valid", 401) }.ask(question) }
        assertEquals(listOf("d"), asked.toList())
        asked.clear()
        assertFailsWith<UnknownHostException> { client("d", "e") { throw UnknownHostException("no net") }.ask(question) }
        assertEquals(listOf("d"), asked.toList())
    }

    @Test fun aSilentModelGetsCompany() {
        val t0 = System.currentTimeMillis()
        assertEquals("from quick", client("slow", "quick", patienceMs = 100) { if (it == "slow") Thread.sleep(3_000); "from $it" }.ask(question))
        assertTrue(System.currentTimeMillis() - t0 < 2_000)
    }

    @Test fun whenEveryModelIsUsedUpItSaysWhenToTryAgain() {
        val c = client("a", "b") { throw used(if (it == "a") perDay else perMinute) }
        val e = assertFailsWith<LlmException> { c.ask(question) }
        assertEquals(now + 36_200, e.retryAt) // b comes back first
        assertTrue("quota" in LlmErrors.friendly(e))
        // Still used up: only the one that wakes first is asked, once, in case the estimate was wrong.
        asked.clear()
        assertFailsWith<LlmException> { c.ask(question) }
        assertEquals(listOf("b"), asked.toList())
    }

    @Test fun oneBusyModelAmongUsedUpOnesIsTheHopefulNews() {
        val e = assertFailsWith<LlmException> { client("a", "b") { throw if (it == "a") LlmException("HTTP 503: overloaded", 503) else used(perDay) }.ask(question) }
        assertEquals(503, e.status)
    }

    /** Sends [lines] one by one, as Google's streamed answer comes. */
    private fun streaming(lines: (String) -> List<String>) = object : HttpTransport {
        val urls = CopyOnWriteArrayList<String>()
        override fun post(url: String, headers: Map<String, String>, body: String) = error("not streamed")
        override fun lines(url: String, headers: Map<String, String>, body: String, onLine: (String) -> Unit) {
            urls += url
            lines(modelOf(url)).forEach(onLine)
        }
    }

    @Test fun theAnswerArrivesPieceByPiece() {
        val http = streaming { listOf("data: ${answer("Hello ")}", "", "data: ${answer("there.")}", "") }
        val got = mutableListOf<String>()
        val c = LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "gemini-3.8-flash"), http, pool = pool)
        assertEquals("Hello there.", c.stream(question) { got += it })
        assertEquals(listOf("Hello ", "Hello there."), got)
        assertTrue(http.urls.single().endsWith("/v1beta/models/gemini-3.8-flash:streamGenerateContent?alt=sse"))
    }

    @Test fun aStreamThatBreaksStartsOverOnTheNextModel() {
        val http = streaming { m ->
            if (m == "a") listOf("data: ${answer("Half an")}", """data: {"error":{"code":503,"message":"overloaded"}}""") else listOf("data: ${answer("Whole.")}")
        }
        val got = mutableListOf<String>()
        val c = LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "a"), http, backups = listOf("b"), pool = pool)
        assertEquals("Whole.", c.stream(question) { got += it })
        assertEquals("Whole.", got.last())
    }

    @Test fun thinkingGoesUpOnlyAsFarAsTheModelNeeds() {
        val levels = mutableListOf<String>()
        val http = HttpTransport { _, _, body ->
            val l = Regex("thinkingLevel\":\"(\\w+)").find(body)?.groupValues?.get(1).orEmpty(); levels += l
            if (l == "minimal") throw LlmException("HTTP 400: Thinking level MINIMAL is not supported for this model.", 400)
            answer("ok")
        }
        val c = LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "gemini-3.8-flash"), http, pool = pool)
        c.ask(question); c.ask(question)
        assertEquals(listOf("minimal", "low", "low"), levels)
        levels.clear()
        LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "gemini-3.8-pro"), http, pool = pool).ask(question)
        assertEquals(listOf("low"), levels) // Pro is never asked for "minimal"
    }

    @Test fun theLineupKeepsFlashForPointingAndStartsChatWithLite() {
        val ids = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-3.8-flash", "gemini-3.9-flash-preview", "gemini-3.5-flash-lite", "gemini-3.8-pro", "gemini-3.8-flash-image", "gemini-embedding-2")
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-flash-lite"), GeminiModels.lineup(ids, GeminiModels.Tier.FAST))
        assertEquals("gemini-3.5-flash-lite", GeminiModels.lineup(ids, GeminiModels.Tier.FAST, chat = true).first())
        assertEquals("gemini-3.8-pro", GeminiModels.lineup(ids, GeminiModels.Tier.SMART).first())
        assertEquals("gemini-3.8-flash", GeminiModels.lineup(ids, GeminiModels.Tier.SMART, chat = true).first())
        // Signed in before TUC kept the list: Google's own aliases stand in.
        assertEquals(listOf(GeminiModels.FAST_ALIAS, GeminiModels.LITE_ALIAS), GeminiModels.lineup(emptyList(), GeminiModels.Tier.FAST))
    }

    @Test fun aPlainShowMeThatWasFoundNeedsNoAi() {
        val home = Frame(FrameSource.SCREEN, 1080, 2400, null, listOf(
            UiElement(1, "Google", "TextView", Rect(100f, 400f, 160f, 200f), clickable = true),
            UiElement(2, "Settings", "TextView", Rect(400f, 400f, 160f, 200f), clickable = true),
        ))
        val brain = TucBrain(LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "m"), HttpTransport { _, _, _ -> error("no AI needed") }))
        val quick = assertNotNull(brain.quickPoint("show me the google", home))
        assertTrue(brain.enough("show me the google", quick.marks))
        assertFalse(brain.enough("show me all the google apps", quick.marks))
        assertFalse(brain.enough("why is google slow", quick.marks))
        assertFalse(brain.enough("show me the google", emptyList()))
    }

    @Test fun jarvisSpeaksEachSentenceAsItIsFinished() {
        val s = Sentences()
        assertEquals(emptyList(), s.next("Gemini 3.8 is"))
        assertEquals(listOf("Gemini 3.8 is new."), s.next("Gemini 3.8 is new. It"))
        assertEquals(emptyList(), s.next("Gemini 3.8 is new. It is **fast**"))
        assertEquals(listOf("It is fast!"), s.next("Gemini 3.8 is new. It is **fast**!", done = true))
        assertEquals(emptyList(), s.next("Gemini 3.8 is new. It is **fast**!", done = true))
        assertEquals(listOf("One.", "Two."), Sentences().next("One. Two.\n\nA long list follows."))
    }
}

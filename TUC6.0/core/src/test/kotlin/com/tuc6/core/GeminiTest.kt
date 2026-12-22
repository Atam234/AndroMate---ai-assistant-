package com.tuc6.core

import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.GeminiModels.Tier
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.LlmException
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.Thinking
import com.tuc6.core.llm.VisionRequest
import com.tuc6.core.llm.Wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeminiTest {
    private fun m(id: String, vararg methods: String) =
        """{"name":"models/$id","supportedGenerationMethods":[${methods.joinToString(",") { "\"$it\"" }}]}"""

    /** A models list as Google returns it: old, new, previews, lite, images, speech, live, embeddings. */
    private val list = """{"models":[
        ${m("gemini-2.5-flash", "generateContent", "countTokens")},
        ${m("gemini-3.6-flash", "generateContent")},
        ${m("gemini-3.8-flash", "generateContent", "countTokens")},
        ${m("gemini-4-flash-preview", "generateContent")},
        ${m("gemini-3.5-flash-lite", "generateContent")},
        ${m("gemini-3.8-flash-image", "generateContent")},
        ${m("gemini-3.8-flash-preview-tts", "generateContent")},
        ${m("gemini-3.1-pro", "generateContent")},
        ${m("gemini-3.8-pro-preview", "generateContent")},
        ${m("gemini-flash-latest", "generateContent")},
        ${m("gemini-live-3.5-flash-preview", "bidiGenerateContent")},
        ${m("gemini-3.6-flash-native-audio-preview", "bidiGenerateContent")},
        ${m("gemini-2.5-flash-native-audio-preview-09-2025", "bidiGenerateContent")},
        ${m("gemini-embedding-001", "embedContent")}
    ],"nextPageToken":"x"}"""

    @Test fun picksTheNewestStableFlashAndPro() {
        val models = GeminiModels.parse(list)
        assertEquals(14, models.size)
        assertEquals("gemini-3.8-flash", GeminiModels.pickBrain(models, Tier.FAST))
        assertEquals("gemini-3.1-pro", GeminiModels.pickBrain(models, Tier.SMART))
        assertEquals("gemini-3.6-flash-native-audio-preview", GeminiModels.pickLive(models))
    }

    @Test fun fallsBackToAPreviewThenTheAlias() {
        val previews = GeminiModels.parse("""{"models":[${m("gemini-4-flash-preview", "generateContent")},${m("gemini-flash-latest", "generateContent")}]}""")
        assertEquals("gemini-4-flash-preview", GeminiModels.pickBrain(previews, Tier.FAST))
        val aliasOnly = GeminiModels.parse("""{"models":[${m("gemini-flash-latest", "generateContent")}]}""")
        assertEquals("gemini-flash-latest", GeminiModels.pickBrain(aliasOnly, Tier.FAST))
        assertEquals("gemini-flash-latest", GeminiModels.pickBrain(aliasOnly, Tier.SMART))
        assertNull(GeminiModels.pickBrain(emptyList(), Tier.FAST))
        assertNull(GeminiModels.pickLive(aliasOnly))
        assertEquals(emptyList(), GeminiModels.parse("""{"error":{"code":400}}"""))
    }

    @Test fun findsTheKeyInWhatWasCopied() {
        val key = "AIza" + "SyA1b2C3d4E5f6G7h8I9j0K-L_mNoPqRsTu"
        assertEquals(key, GeminiModels.findKey(key))
        assertEquals(key, GeminiModels.findKey("  API key: $key\n"))
        assertNull(GeminiModels.findKey("hello"))
        assertNull(GeminiModels.findKey(null))
        assertNull(GeminiModels.findKey("AIzaShort"))
    }

    /** Every key made in AI Studio since 28 May 2026 is an auth key ("AQ."), not "AIza". */
    @Test fun findsTheNewAuthKeyToo() {
        val key = "AQ." + "Ab8RN6JfakeFAKEfake_FAKE-fakeFAKEfakeFAKEfakeFAKEORRg"
        assertEquals(key, GeminiModels.findKey(key))
        assertEquals(key, GeminiModels.findKey("Gemini API Key: $key\n"))
        assertEquals(key, GeminiModels.findKey("My key is $key."))
        // Cut short on the screen: not the key.
        assertNull(GeminiModels.findKey("AQ.Ab8RN6J...ORRg"))
        assertNull(GeminiModels.findKey("AQ.Ab8RN6JfakeFAKEfake_FAKE-fakeFAKE…"))
        assertNull(GeminiModels.findKey("…ORRg"))
        assertNull(GeminiModels.findKey("FAQ.answers-and-questions-about-the-whole-app"))
    }

    @Test fun aPastedKeyOfAnUnknownShapeIsLeftToGoogle() {
        assertEquals("ZZ9.some-future-key-format_123", GeminiModels.pastedKey(" ZZ9.some-future-key-format_123\n"))
        assertNull(GeminiModels.findKey("ZZ9.some-future-key-format_123")) // never taken without being asked
        assertNull(GeminiModels.pastedKey("a sentence with several words in it"))
        assertNull(GeminiModels.pastedKey("https://aistudio.google.com/apikey"))
        assertNull(GeminiModels.pastedKey(""))
    }

    @Test fun triesProThenFlashThenTheAlias() {
        val models = GeminiModels.parse(list)
        assertEquals(listOf("gemini-3.1-pro", "gemini-3.8-flash", "gemini-flash-latest"), GeminiModels.candidates(models, Tier.SMART))
        assertEquals(listOf("gemini-3.8-flash", "gemini-flash-latest"), GeminiModels.candidates(models, Tier.FAST))
        assertEquals(listOf("gemini-flash-latest"), GeminiModels.candidates(emptyList(), Tier.FAST))
    }

    @Test fun gemini3ThinksLowWithItsOwnTemperature() {
        val new = ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "gemini-3.8-flash")
        val body = Wire.build(new, VisionRequest("s", "q", null, 0, 0)).body.toString()
        assertTrue("\"thinkingLevel\":\"low\"" in body, body)
        assertFalse("temperature" in body, body)
        assertFalse("thinking" in Wire.build(new, VisionRequest("s", "q", null, 0, 0), Thinking.NONE).body.toString())
        val old = Wire.build(new.copy(model = "gemini-2.5-flash"), VisionRequest("s", "q", null, 0, 0)).body.toString()
        assertTrue("\"temperature\":0" in old && "thinking" !in old, old)
        assertTrue(GeminiModels.modern("gemini-flash-latest"))
        assertEquals("Gemini 3.8 Flash", GeminiModels.pretty("gemini-3.8-flash"))
    }

    @Test fun aModelWithoutThinkingLevelsIsAskedAgainWithout() {
        val bodies = mutableListOf<String>()
        val http = HttpTransport { _, _, body ->
            bodies += body
            if ("thinkingLevel" in body) throw LlmException("HTTP 400: Thinking level is not supported for this model.", 400)
            """{"candidates":[{"content":{"parts":[{"text":"OK"}]},"finishReason":"STOP"}]}"""
        }
        val client = LlmClient(ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "gemini-3.8-flash"), http)
        assertEquals("OK", client.ask(VisionRequest("", "q", null, 0, 0)))
        assertEquals("OK", client.ask(VisionRequest("", "q", null, 0, 0)))
        assertEquals(3, bodies.size) // the second question goes straight without the level
    }
}

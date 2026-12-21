package com.tuc6.core

import com.tuc6.core.agent.TucBrain
import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.grounding.GroundingParser
import com.tuc6.core.grounding.Prompts
import com.tuc6.core.llm.Hedge
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.llm.LlmException
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.VisionRequest
import com.tuc6.core.llm.Wire
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.MarkTarget
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.FastPointer
import com.tuc6.core.snap.PhraseFinder
import com.tuc6.core.snap.TextMatch
import com.tuc6.core.tour.Inventory
import com.tuc6.core.tour.Tour
import com.tuc6.core.tour.TourIntent
import com.tuc6.core.tour.TourItem
import com.tuc6.core.tour.TourTracker
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pointing accuracy, sturdier AI calls, and "isa-isahin" in the camera. */
class VisionTest {
    private val gemini = ProviderConfig(ProviderKind.GEMINI, "https://g", "k", "gemini-2.5-flash")

    private val desk = Frame(
        FrameSource.CAMERA, 1000, 800, ByteArray(1),
        listOf(
            UiElement(5000, "cup", "Object", Rect(100f, 400f, 120f, 160f), UiElement.Kind.OBJECT, confidence = 0.8f),
            UiElement(5001, "laptop", "Object", Rect(400f, 200f, 400f, 300f), UiElement.Kind.OBJECT, confidence = 0.9f),
            UiElement(5002, "clock", "Object", Rect(850f, 40f, 100f, 100f), UiElement.Kind.OBJECT, confidence = 0.7f),
            UiElement(1000, "NOTEBOOK", "Text", Rect(120f, 650f, 200f, 40f), UiElement.Kind.OCR_LINE),
        ),
    )

    @Test fun geminiCoordinatesAreReadYFirst() {
        assertEquals(CoordSpace.ThousandYX, Wire.coordSpace(gemini, 1000, 800))
        // A tag box from Gemini: ymin,xmin,ymax,xmax.
        val m = GroundingParser.parse("Ayan ang gear. [ARROW:100,800,200,900:gear icon]", CoordSpace.ThousandYX)
        val r = (m[0].target as MarkTarget.Place).rect
        assertEquals(0.8f, r.x, 1e-4f); assertEquals(0.1f, r.y, 1e-4f); assertEquals(0.1f, r.w, 1e-4f)
        // A point answer [y, x], and the same numbers read x first for other models.
        val p = GroundingParser.parsePoint("""[{"point": [250, 750], "label": "gear"}]""", CoordSpace.ThousandYX)!!
        assertEquals(0.75f, p.x, 1e-4f); assertEquals(0.25f, p.y, 1e-4f)
        val u = GroundingParser.parsePoint("(250, 750)", CoordSpace.Thousand)!!
        assertEquals(0.25f, u.x, 1e-4f)
        // The element list Gemini reads is in its own order too.
        val list = Prompts.elementList(desk, CoordSpace.ThousandYX)
        assertTrue("box_2d" in list)
        assertTrue("5000: Object \"cup\" @500,100,700,220" in list, list)
        assertTrue("[y, x]" in Prompts.ground("the gear", CoordSpace.ThousandYX))
    }

    @Test fun geminiGetsRoomToThinkAndSaysWhyWhenEmpty() {
        val body = Wire.build(gemini, VisionRequest("s", "q", null, 0, 0)).body.toString()
        assertTrue("\"maxOutputTokens\":8192" in body, body)
        val empty = """{"candidates":[{"content":{"parts":[{"text":"thinking…","thought":true}]},"finishReason":"MAX_TOKENS"}]}"""
        val e = assertFailsWith<LlmException> { Wire.text(gemini, empty) }
        assertTrue("MAX_TOKENS" in e.message!!)
        assertEquals("Ok", Wire.text(gemini, """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"Ok"}]},"finishReason":"STOP"}]}"""))
    }

    @Test fun busyServerIsTriedAgainButQuotaIsNot() {
        val calls = AtomicInteger()
        val flaky = HttpTransport { _, _, _ ->
            if (calls.incrementAndGet() == 1) throw LlmException("HTTP 503: overloaded", 503)
            """{"choices":[{"message":{"content":"ok"}}]}"""
        }
        val cfg = ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://x/v1", "k", "m")
        assertEquals("ok", LlmClient(cfg, flaky, Hedge(retryPauseMs = 1)).ask(VisionRequest("", "q", null, 0, 0)))
        assertEquals(2, calls.get())

        val quotaCalls = AtomicInteger()
        val quota = HttpTransport { _, _, _ -> quotaCalls.incrementAndGet(); throw LlmException("HTTP 429: Resource has been exhausted", 429) }
        val e = assertFailsWith<LlmException> { LlmClient(cfg, quota, Hedge(retryPauseMs = 1)).ask(VisionRequest("", "q", null, 0, 0)) }
        assertEquals(1, quotaCalls.get())
        assertTrue("quota" in LlmErrors.friendly(e))
        assertTrue("Sign in with Google" in LlmErrors.friendly(LlmException("HTTP 400: API key not valid", 400)))
        assertTrue("gemini-9" in LlmErrors.friendly(LlmException("HTTP 404: models/gemini-9 is not found", 404), "gemini-9"))
    }

    @Test fun slowCallGetsATwin() {
        val calls = AtomicInteger()
        val slowFirst = HttpTransport { _, _, _ ->
            if (calls.incrementAndGet() == 1) Thread.sleep(3_000)
            """{"choices":[{"message":{"content":"twin"}}]}"""
        }
        val cfg = ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://x/v1", "k", "m")
        val t0 = System.currentTimeMillis()
        assertEquals("twin", LlmClient(cfg, slowFirst, Hedge(hedgeAfterMs = 100)).ask(VisionRequest("", "q", null, 0, 0)))
        assertTrue(System.currentTimeMillis() - t0 < 2_000)
    }

    @Test fun fuzzyWordsAndPhrases() {
        assertTrue(TextMatch.sameWord("bluetooth", "bluetoath"))
        assertTrue(TextMatch.sameWord("mourinhos", "mourinho"))
        assertFalse(TextMatch.sameWord("wifi", "wife"))
        val feed = Frame(
            FrameSource.SCREEN, 1080, 2400, null,
            listOf(
                UiElement(1000, "Mourinho's doing things differently", "Text", Rect(40f, 900f, 900f, 60f), UiElement.Kind.OCR_LINE),
                UiElement(1001, "Mourinho's", "Word", Rect(40f, 900f, 200f, 60f), UiElement.Kind.OCR_WORD),
                UiElement(1002, "doing", "Word", Rect(250f, 900f, 120f, 60f), UiElement.Kind.OCR_WORD),
                UiElement(1, "Subscriptions", "Button", Rect(500f, 2250f, 200f, 120f), clickable = true),
            ),
        )
        val hits = PhraseFinder.find("the Mourinhos video", feed)
        assertEquals(1, hits.size)
        assertEquals(1001, feed.elements.first { it.bounds == hits[0].rect }.id)
        assertTrue(PhraseFinder.find("Subscriptons", feed).isNotEmpty())
        assertTrue(PhraseFinder.find("the cats", feed).isEmpty())
        // The quick pointer uses it when the question names words, not a whole control.
        val a = TucBrain(LlmClient(gemini, HttpTransport { _, _, _ -> "" })).quickPoint("nasaan ang mourinho doing", feed)
        assertNotNull(a)
    }

    @Test fun tagalogNamesFindEnglishThings() {
        assertEquals(5002, FastPointer.pick("nasaan ang orasan", desk)?.id)
        assertEquals(5000, FastPointer.pick("saan ang tasa ko", desk)?.id)
        val a = TucBrain(LlmClient(gemini, HttpTransport { _, _, _ -> "" })).quickPoint("nasaan ang orasan", desk)!!
        assertEquals("clock", a.marks[0].label) // asked in Tagalog, labelled in English
        assertNull(FastPointer.pick("nasaan ang aso", desk))
    }

    @Test fun inventoryFromGeminiSnapsOntoDetections() {
        val reply = """```json
[{"box_2d": [500, 100, 700, 220], "label": "tasa", "info": "May kape pa."},
 {"box_2d": [250, 400, 625, 800], "label": "laptop", "info": "Bukas ang screen."},
 {"box_2d": [800, 120, 860, 320], "label": "kuwaderno", "info": "Nakasulat: NOTEBOOK."},
 {"id": 5002, "label": "orasan", "info": "Alas-tres na."}]
```"""
        val raw = Inventory.parse(reply, CoordSpace.ThousandYX, desk)
        assertEquals(4, raw.size)
        assertEquals(Certainty.APPROXIMATE, raw[0].certainty)
        assertEquals(Rect(850f, 40f, 100f, 100f), raw[3].rect)
        val merged = Inventory.merge(raw, desk)
        assertEquals(4, merged.size)
        val cup = merged.first { it.label == "tasa" }
        assertEquals(Rect(100f, 400f, 120f, 160f), cup.rect)
        assertEquals(Certainty.CONFIRMED, cup.certainty)
        assertEquals("cup", cup.detection)
        // Reading order: the clock (top) first, then the cup and the laptop side by side, the notebook last.
        assertEquals(listOf("orasan", "tasa", "laptop", "kuwaderno"), merged.map { it.label })
        // The whole tour through the brain, Gemini wire and all.
        val http = HttpTransport { _, _, _ -> """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(reply)}}]},"finishReason":"STOP"}]}""" }
        assertEquals(4, TucBrain(LlmClient(gemini, http)).inventory(desk).size)
    }

    @Test fun offlineTourUsesTheDetectionsEnglishNames() {
        val items = Inventory.order(Inventory.fromDetections(desk))
        assertEquals(listOf("clock", "laptop", "cup"), items.map { it.label })
        val tour = Tour(items)
        assertEquals("One: clock.", tour.speech())
        assertTrue(tour.next()); assertTrue(tour.next()); assertFalse(tour.next())
        assertEquals("Three: cup.", tour.speech())
        assertTrue(tour.previous())
    }

    @Test fun tourWordsAndSteering() {
        assertTrue(TourIntent.asksForTour("Isa-isahin mo nga"))
        assertTrue(TourIntent.asksForTour("ano ano ang mga nakikita mo"))
        assertTrue(TourIntent.asksForTour("what do you see?"))
        assertFalse(TourIntent.asksForTour("nasaan ang tasa"))
        assertEquals(TourIntent.Command.NEXT, TourIntent.command("Susunod"))
        assertEquals(TourIntent.Command.STOP, TourIntent.command("tama na"))
        assertNull(TourIntent.command("nasaan ang tasa"))
    }

    @Test fun tourMarksFollowTheCamera() {
        val items = listOf(
            TourItem(Rect(100f, 400f, 120f, 160f), "tasa", detection = "cup"),
            TourItem(Rect(500f, 600f, 100f, 50f), "kuwaderno", certainty = Certainty.APPROXIMATE),
        )
        // The camera moved 30 px left: the cup is found again there, the notebook slides with it.
        val now = listOf(UiElement(1, "cup", "Object", Rect(70f, 402f, 120f, 160f), UiElement.Kind.OBJECT))
        val moved = TourTracker.follow(items, now)
        assertEquals(Rect(70f, 402f, 120f, 160f), moved[0].rect)
        assertEquals(470f, moved[1].rect.x, 0.01f)
        assertEquals(602f, moved[1].rect.y, 0.01f)
    }

    @Test fun groundAsksGeminiInItsOwnFormat() {
        var sent = ""
        val http = HttpTransport { _, _, body -> sent = body; """{"candidates":[{"content":{"parts":[{"text":"[{\"point\": [600, 160], \"label\": \"cup\"}]"}]},"finishReason":"STOP"}]}""" }
        val m = TucBrain(LlmClient(gemini, http)).ground("the white cup", desk, MarkShape.ARROW)!!
        assertTrue("[y, x]" in sent)
        // [600, 160] is y first: (160, 480) in the 1000x800 picture, inside the cup's box, so it snaps onto it.
        assertEquals(5000, m.elementId)
        assertEquals(Certainty.CONFIRMED, m.certainty)
    }

    /** The home screen from the user's report: five app icons, the AI names five and tags two. */
    @Test fun everyNamedThingGetsItsMark() {
        val home = Frame(
            FrameSource.SCREEN, 1080, 2400, null,
            listOf("Claude", "ChatGPT", "Gemini", "Wikipedia", "ElevenReader").mapIndexed { i, name ->
                UiElement(i + 1, name, "TextView", Rect(20f + i * 210f, 400f, 190f, 220f), clickable = true)
            } + UiElement(9, "Search", "ImageView", Rect(60f, 170f, 960f, 130f), clickable = true),
        )
        assertTrue(com.tuc6.core.snap.Mentions.wantsMany("ituro mo lahat ng AI app"))
        assertTrue(com.tuc6.core.snap.Mentions.wantsMany("show me all of them"))
        assertFalse(com.tuc6.core.snap.Mentions.wantsMany("nasaan ang Settings"))
        val reply = "Narito silang lahat: si Claude, si ChatGPT, at si Gemini. [ARROW:1] Kasama rin ang Wikipedia at ang ElevenReader sa dulo. [ARROW:4]"
        var prompt = ""
        val http = HttpTransport { _, _, body -> prompt = body; """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(reply)}}]},"finishReason":"STOP"}]}""" }
        val a = TucBrain(LlmClient(gemini, http)).ask("ituro mo lahat ng AI app", home)
        assertTrue("mark every one of them" in prompt)
        assertEquals(listOf("Claude", "ChatGPT", "Gemini", "Wikipedia", "ElevenReader"), a.marks.map { it.label })
        assertEquals(listOf(1, 2, 3, 4, 5), a.marks.map { it.elementId })
        assertEquals("1 Claude · 2 ChatGPT · 3 Gemini · 4 Wikipedia · 5 ElevenReader", com.tuc6.core.snap.Mentions.legend(a.marks))
        // A plain answer about one thing does not pick up the generic "Search".
        val one = TucBrain(LlmClient(gemini, HttpTransport { _, _, _ -> """{"candidates":[{"content":{"parts":[{"text":"Ito ang Claude. [ARROW:1] Search is above."}]},"finishReason":"STOP"}]}""" }))
            .ask("nasaan ang Claude", home)
        assertEquals(listOf(1), one.marks.map { it.elementId })
    }
}

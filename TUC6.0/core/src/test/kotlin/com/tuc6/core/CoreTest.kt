package com.tuc6.core

import com.tuc6.core.agent.TucBrain
import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.grounding.GroundingParser
import com.tuc6.core.lesson.LessonRunner
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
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
import com.tuc6.core.overlay.ArrowLayout
import com.tuc6.core.snap.FastPointer
import com.tuc6.core.snap.Snapper
import com.tuc6.core.vision.FrameHash
import com.tuc6.core.vision.FramePacer
import com.tuc6.core.vision.ImageBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    private val settingsScreen = Frame(
        FrameSource.SCREEN, 1080, 2400, null,
        listOf(
            UiElement(1, "Network & internet", "TextView", Rect(40f, 300f, 1000f, 150f), clickable = true),
            UiElement(2, "Wi-Fi", "Switch", Rect(40f, 460f, 1000f, 150f), clickable = true),
            UiElement(3, "Bluetooth", "TextView", Rect(40f, 620f, 1000f, 150f), clickable = true),
            UiElement(4, "Delete account", "Button", Rect(40f, 2000f, 1000f, 150f), clickable = true),
            UiElement(5, "Password", "EditText", Rect(40f, 1800f, 1000f, 120f), editable = true, password = true),
        ),
        "com.android.settings",
    )

    @Test fun parsesNusTags() {
        val m = GroundingParser.parse("""Open Wi-Fi here. [ARROW:"Wi-Fi"] Then this. [CIRCLE:3] The chart. [BOX:0.1,0.2,0.5,0.4:chart] [ARROW:"Total" -> "Tax"] [WRONG:"27" = 15]""")
        assertEquals(5, m.size)
        assertEquals(MarkTarget.Words("Wi-Fi"), m[0].target)
        assertEquals(MarkTarget.ElementId(3), m[1].target)
        val p = m[2].target as MarkTarget.Place
        assertEquals(0.1f, p.rect.x, 1e-4f); assertEquals(0.4f, p.rect.w, 1e-4f); assertEquals("chart", p.label)
        assertEquals(MarkShape.LINK, m[3].shape)
        assertEquals("15", m[4].note)
    }

    @Test fun parsesUGroundPoint() {
        val p = GroundingParser.parsePoint("(500, 250)")!!
        assertEquals(0.5f, p.x, 1e-4f); assertEquals(0.25f, p.y, 1e-4f); assertTrue(p.isPoint)
    }

    @Test fun parsesXiaomiLensBoxAndIgnoresThinking() {
        val m = GroundingParser.parse("<think><bbox>[0, 0, 10, 10]</bbox></think>The cat <bbox>[100, 200, 300, 400]</bbox><mask><|mask|></mask>")
        assertEquals(1, m.size)
        val r = (m[0].target as MarkTarget.Place).rect
        assertEquals(0.1f, r.x, 1e-4f); assertEquals(0.2f, r.y, 1e-4f); assertEquals(0.2f, r.w, 1e-4f)
    }

    @Test fun parsesQwenAndGemini() {
        val q = GroundingParser.parse("<|object_ref_start|>mug<|object_ref_end|><|box_start|>(100,100),(200,300)<|box_end|>")
        assertEquals("mug", q[0].label)
        val g = GroundingParser.parse("""```json
[{"box_2d": [100, 200, 300, 400], "label": "cup"}]
```""")
        val r = (g[0].target as MarkTarget.Place).rect
        assertEquals(0.2f, r.x, 1e-4f); assertEquals(0.1f, r.y, 1e-4f); assertEquals("cup", g[0].label)
    }

    @Test fun claudePixelsAreDividedByImageSize() {
        val m = GroundingParser.parse("[ARROW:540,1200,600,1260:gear]", CoordSpace.Pixels(1080, 2400))
        val r = (m[0].target as MarkTarget.Place).rect
        assertEquals(0.5f, r.x, 1e-4f); assertEquals(0.5f, r.y, 1e-4f)
    }

    @Test fun speakableDropsTags() {
        assertEquals("Tap Wi-Fi.", GroundingParser.speakable("Tap Wi-Fi [ARROW:\"Wi-Fi\"]."))
    }

    @Test fun snapsWordsAndPointsOntoRealElements() {
        val s = Snapper()
        val words = s.place(GroundingParser.parse("[ARROW:\"wifi\"]").first(), settingsScreen)
        // "wifi" vs "Wi-Fi" normalizes to "wi fi": not equal, so it falls to the grounder; quoted exact works:
        assertNull(words)
        val exact = s.place(GroundingParser.parse("[ARROW:\"Wi-Fi\"]").first(), settingsScreen)!!
        assertEquals(2, exact.elementId); assertEquals(Certainty.CONFIRMED, exact.certainty)
        val point = s.place(GroundingParser.parse("(500, 290)").first(), settingsScreen)!!
        assertEquals(3, point.elementId)
        val nothing = s.place(GroundingParser.parse("(500, 50)").first(), settingsScreen)!!
        assertEquals(Certainty.APPROXIMATE, nothing.certainty)
        assertNull(s.place(GroundingParser.parse("[UNDERLINE:\"not on screen\"]").first(), settingsScreen))
    }

    @Test fun fastPointerTagalogAndEnglish() {
        assertEquals("bluetooth", FastPointer.subject("Saan ang Bluetooth?"))
        assertEquals(3, FastPointer.pick("Nasaan ang Bluetooth po", settingsScreen)?.id)
        assertEquals(2, FastPointer.pick("where is the Wi-Fi button", settingsScreen)?.id)
        assertNull(FastPointer.pick("where is delete account", settingsScreen), "irreversible: wait for the model")
        assertNull(FastPointer.pick("what is this app about", settingsScreen))
    }

    @Test fun brainUsesLlmThenGrounder() {
        val brainHttp = HttpTransport { _, _, _ -> """{"content":[{"type":"text","text":"Tap Bluetooth. [ARROW:\"Bluetooth\"] Then the gear. [FIND:the gear icon]"}],"stop_reason":"end_turn"}""" }
        val groundHttp = HttpTransport { _, _, _ -> """{"choices":[{"message":{"content":"(100, 25)"}}]}""" }
        val brain = TucBrain(
            LlmClient(ProviderConfig(ProviderKind.ANTHROPIC, "https://x", "k", "claude-opus-5-5"), brainHttp),
            LlmClient(ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://y/v1", "k", "osunlp/UGround-V1-7B"), groundHttp),
        )
        val a = brain.ask("how do I pair my earbuds", settingsScreen)
        assertEquals("Tap Bluetooth. Then the gear.", a.speech)
        assertEquals(2, a.marks.size)
        assertEquals(3, a.marks[0].elementId)
        assertEquals(Certainty.APPROXIMATE, a.marks[1].certainty)
    }

    @Test fun anthropicWireHasNoTemperatureAndRightHeaders() {
        val w = Wire.build(ProviderConfig(ProviderKind.ANTHROPIC, "https://api.anthropic.com", "k", "claude-opus-5-5"), VisionRequest("s", "q", byteArrayOf(1, 2), 10, 10))
        assertEquals("https://api.anthropic.com/v1/messages", w.url)
        assertEquals("2026-10-21", w.headers["anthropic-version"])
        assertTrue("temperature" !in w.body)
        assertTrue(w.body.toString().indexOf("\"image\"") < w.body.toString().indexOf("\"text\":\"q\""))
    }

    @Test fun passwordsAreRedacted() {
        val list = com.tuc6.core.grounding.Prompts.elementList(settingsScreen, CoordSpace.Thousand)
        assertTrue("(password field)" in list)
    }

    @Test fun chatHistoryGoesIntoThePromptLastTurnsOnly() {
        val turns = (1..6).map { "q$it" to "a$it" }
        val p = com.tuc6.core.grounding.Prompts.user("and then?", settingsScreen, CoordSpace.Thousand, turns)
        assertTrue("User: q6" in p && "TUC: a6" in p && "q2" !in p)
        assertTrue(p.trimEnd().endsWith("Question: and then?"))
    }

    @Test fun frameHashNoticesChange() {
        val a = FrameHash.hash(IntArray(FrameHash.GRID_W * FrameHash.GRID_H) { it % 7 * 30 })
        val b = FrameHash.hash(IntArray(FrameHash.GRID_W * FrameHash.GRID_H) { (it * 13) % 255 })
        assertTrue(!FrameHash.changed(a, a)); assertTrue(FrameHash.changed(a, b))
        val pacer = FramePacer()
        assertTrue(pacer.shouldSend(0, speaking = true, hash = a))
        assertTrue(!pacer.shouldSend(500, speaking = true, hash = b))
        assertTrue(pacer.shouldSend(1100, speaking = true, hash = b))
        assertTrue(!pacer.shouldSend(2200, speaking = false, hash = a), "idle is 0.3 fps")
    }

    @Test fun claudeImageSize() {
        assertEquals(1080 to 2400, ImageBudget.claudeSize(1080, 2400, 2576, 4784).let { if (it.second <= 2576) it else it })
        val (w, h) = ImageBudget.claudeSize(1440, 3200, 2576, 4784)
        assertTrue(Math.ceil(w / 28.0) * Math.ceil(h / 28.0) <= 4784 && h <= 2576)
    }

    @Test fun arrowSignStaysOnScreenAndOffTarget() {
        val screen = Rect(0f, 0f, 1080f, 2400f)
        val target = Rect(900f, 60f, 140f, 100f)
        val a = ArrowLayout.layout(target, 420f, 140f, screen)
        assertTrue(screen.contains(a.sign)); assertNull(a.sign.intersect(target))
        assertTrue((a.tip - target.center).length < (a.tail - target.center).length)
    }

    @Test fun lessonParsesAndCompletesOnTap() {
        val lesson = LessonRunner.parse("""Sure: {"title":"BT","steps":[{"title":"Open Bluetooth","why":"pairing lives here","target":"Bluetooth","until":{"type":"tap"}},{"title":"Done","until":{"type":"manual"}}]}""")
        val r = LessonRunner(lesson)
        assertNotNull(r.target(settingsScreen))
        assertTrue(!r.onTap(10f, 10f, settingsScreen, null))
        assertTrue(r.onTap(500f, 700f, settingsScreen, null))
        assertEquals("Done", r.step?.title)
    }
}

package com.tuc6.core

import com.tuc6.core.agent.AgentAction
import com.tuc6.core.agent.AgentEvent
import com.tuc6.core.agent.AgentLoop
import com.tuc6.core.agent.AgentParser
import com.tuc6.core.agent.AgentPhone
import com.tuc6.core.agent.AgentStep
import com.tuc6.core.agent.RiskPolicy
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Target
import com.tuc6.core.agent.Toggle
import com.tuc6.core.agent.Wake
import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.llm.HttpTransport
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentTest {
    private val screen = Frame(
        FrameSource.SCREEN, 1000, 2000, null,
        listOf(
            UiElement(1, "Search", "EditText", Rect(50f, 100f, 900f, 100f), clickable = true, editable = true),
            UiElement(2, "Send", "Button", Rect(800f, 1800f, 150f, 100f), clickable = true),
            UiElement(3, "Password", "EditText", Rect(50f, 400f, 900f, 100f), editable = true, password = true),
            UiElement(4, "Bluetooth", "Switch", Rect(50f, 600f, 900f, 100f), clickable = true),
            UiElement(5, "Video call", "ImageButton", Rect(700f, 50f, 100f, 100f), clickable = true),
        ),
        "com.example",
    )

    @Test fun wakeWordFindsTheCommandInManySpellings() {
        assertEquals("buksan ang YouTube", Wake.command("Jarvis, buksan ang YouTube"))
        assertEquals("i-on ang Bluetooth", Wake.command("hey dyarbis i-on ang Bluetooth"))
        assertEquals("", Wake.command("Jarvis"))
        assertNull(Wake.command("buksan ang YouTube"))
        assertEquals("open camera", Wake.command("Friday open camera", name = "Friday"))
    }

    @Test fun routerSplitsQuestionsFromOrders() {
        assertEquals(Router.Mode.POINT, Router.route("Saan ang Bluetooth?"))
        assertEquals(Router.Mode.POINT, Router.route("how do I turn on dark mode"))
        assertEquals(Router.Mode.DO, Router.route("buksan ang YouTube at i-play ang lofi"))
        assertEquals(Router.Mode.DO, Router.route("i-on ang wifi"))
        assertEquals(Router.Mode.DO, Router.route("Pakibuksan ang Messenger"))
        assertEquals(Router.Mode.POINT, Router.route("ituro ang play store"))
        assertEquals(Router.Mode.POINT, Router.route("Pakituro mo nga ang Play Store"))
        assertEquals(Router.Mode.POINT, Router.route("jarvis ipakita mo kung nasaan ang camera"))
        assertEquals(Router.Mode.POINT, Router.route("pwede mo bang ituro ang settings"))
        assertEquals(Router.Mode.DO, Router.route("buksan ang Settings at ituro ang Wi-Fi"))
        assertEquals(Router.Mode.DO, Router.route("hanapin sa YouTube ang lofi"))
    }

    @Test fun parsesActionsInFencesAndScalesPoints() {
        val tap = AgentParser.parse("Sure!\n```json\n{\"action\":\"tap\",\"id\":4,\"say\":\"Bluetooth\"}\n```", CoordSpace.Thousand, screen)
        assertEquals(AgentAction.Tap(Target.Element(4)), tap.action)
        val pt = AgentParser.parse("""{"action":"tap","x":500,"y":250}""", CoordSpace.Thousand, screen).action as AgentAction.Tap
        assertEquals(Target.Point(500f, 500f), pt.target)
        val px = AgentParser.parse("""{"action":"tap","x":500,"y":250}""", CoordSpace.Pixels(1000, 2000), screen).action as AgentAction.Tap
        assertEquals(Target.Point(500f, 250f), px.target)
        val type = AgentParser.parse("""{"action":"type","id":1,"text":"lofi {music}","enter":"true"}""", CoordSpace.Thousand, screen).action
        assertEquals(AgentAction.Type(Target.Element(1), "lofi {music}", true), type)
        assertEquals(AgentAction.Setting(Toggle.WIFI, false), AgentParser.parse("""{"action":"setting","name":"Wi-Fi","on":false}""", CoordSpace.Thousand, screen).action)
        assertFailsWith<IllegalArgumentException> { AgentParser.parse("""{"action":"shell","cmd":"rm -rf /"}""", CoordSpace.Thousand, screen) }
    }

    @Test fun riskPolicyBlocksSecretsAndAsksBeforeSending() {
        fun v(a: AgentAction, risky: Boolean = false) = RiskPolicy.check(AgentStep(a, "", risky), screen)
        assertIs<RiskPolicy.Verdict.Block>(v(AgentAction.Type(Target.Element(3), "hunter2", false)))
        assertIs<RiskPolicy.Verdict.Block>(v(AgentAction.Type(Target.Element(1), "4111 1111 1111 1111", false)))
        assertIs<RiskPolicy.Verdict.Confirm>(v(AgentAction.Tap(Target.Element(2))))
        assertIs<RiskPolicy.Verdict.Confirm>(v(AgentAction.Tap(Target.Point(850f, 1850f))))
        assertIs<RiskPolicy.Verdict.Confirm>(v(AgentAction.Tap(Target.Element(5))))
        assertIs<RiskPolicy.Verdict.Confirm>(v(AgentAction.Setting(Toggle.AIRPLANE, true)))
        assertIs<RiskPolicy.Verdict.Confirm>(v(AgentAction.Home, risky = true))
        assertEquals(RiskPolicy.Verdict.Allow, v(AgentAction.Tap(Target.Element(4))))
        assertEquals(RiskPolicy.Verdict.Allow, v(AgentAction.Type(Target.Element(1), "lofi", true)))
    }

    @Test fun shellTemplatesTakeOnlyNumbersAndPackageNames() {
        assertEquals("svc wifi enable", ShellCommands.setting(Toggle.WIFI, true))
        assertEquals("input tap 10 20", ShellCommands.tap(Pt(10.4f, 20.9f)))
        assertTrue(ShellCommands.brightness(100).endsWith("screen_brightness 255"))
        assertEquals("monkey -p com.google.android.youtube -c android.intent.category.LAUNCHER 1", ShellCommands.launch("com.google.android.youtube"))
        assertFailsWith<IllegalArgumentException> { ShellCommands.launch("com.x; reboot") }
    }

    private class FakeBrain(private val replies: List<String>) : HttpTransport {
        var i = 0
        val bodies = mutableListOf<String>()
        override fun post(url: String, headers: Map<String, String>, body: String): String {
            bodies += body
            val text = replies[minOf(i++, replies.lastIndex)].replace("\"", "\\\"")
            return """{"choices":[{"message":{"content":"$text"}}]}"""
        }
    }

    private class ScriptPhone(private val frame: Frame, private val yes: Boolean) : AgentPhone {
        val done = mutableListOf<AgentAction>()
        var asked = 0
        override fun look() = frame
        override fun perform(action: AgentAction, frame: Frame): String { done += action; return "ok" }
        override fun confirm(step: AgentStep, reason: String): Boolean { asked++; return yes }
        override fun report(event: AgentEvent) {}
        override val abilities = "Shizuku: OFF"
    }

    private fun client(vararg replies: String) =
        LlmClient(ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://x/v1", "k", "m"), FakeBrain(replies.toList()))

    @Test fun loopActsUntilDoneAndStopsWhenTheUserSaysNo() {
        val phone = ScriptPhone(screen, yes = true)
        val r = AgentLoop(client("""{"action":"open_app","app":"Chat"}""", "oops not json", """{"action":"tap","id":4}""", """{"action":"done","say":"Tapos na"}"""), phone).run("on bluetooth")
        assertTrue(r.ok); assertEquals("Tapos na", r.message)
        assertEquals(listOf(AgentAction.OpenApp("Chat"), AgentAction.Tap(Target.Element(4))), phone.done)

        val shy = ScriptPhone(screen, yes = false)
        val r2 = AgentLoop(client("""{"action":"tap","id":2,"say":"Ipapadala"}"""), shy).run("send it")
        assertFalse(r2.ok); assertEquals(1, shy.asked); assertTrue(shy.done.isEmpty())
    }

    @Test fun aPlannedRunDoesSeveralActionsForOneAnswer() {
        val phone = ScriptPhone(screen, yes = true)
        val brain = FakeBrain(listOf(
            // The third aims at an element of the old screen, so the run stops before it.
            """[{"action":"tap","id":1,"say":"Search"},{"action":"type","text":"lofi","enter":true},{"action":"tap","id":2}]""",
            """{"action":"done","say":"Hinanap ko na"}""",
        ))
        val r = AgentLoop(LlmClient(ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://x/v1", "k", "m"), brain), phone).run("hanapin ang lofi")
        assertTrue(r.ok)
        assertEquals(listOf(AgentAction.Tap(Target.Element(1)), AgentAction.Type(null, "lofi", true)), phone.done)
        assertEquals(2, brain.bodies.size)
    }

    @Test fun aScreenFullOfNamedControlsGoesAsTextUntilTheModelAsksToLook() {
        val rich = Frame(FrameSource.SCREEN, 1000, 2000, ByteArray(16),
            (1..10).map { UiElement(it, "Item $it", "Button", Rect(50f, it * 150f, 900f, 100f), clickable = true) }, "com.example")
        val phone = object : AgentPhone {
            val done = mutableListOf<AgentAction>()
            override fun look() = rich
            override fun glance() = Frame(FrameSource.SCREEN, 1000, 2000, null, rich.elements, "com.example")
            override fun perform(action: AgentAction, frame: Frame): String { done += action; return "ok" }
            override fun confirm(step: AgentStep, reason: String) = true
            override fun report(event: AgentEvent) {}
            override val abilities = ""
        }
        val brain = FakeBrain(listOf(
            """{"action":"tap","id":3}""",
            """{"action":"look"}""",
            """{"action":"done","say":"Tapos"}""",
        ))
        val r = AgentLoop(LlmClient(ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://x/v1", "k", "m"), brain), phone).run("buksan ang item 3")
        assertTrue(r.ok)
        assertTrue("image_url" in brain.bodies[0], "the first look has the picture")
        assertFalse("image_url" in brain.bodies[1], "then text only")
        assertTrue("No screenshot this step" in brain.bodies[1])
        assertTrue("image_url" in brain.bodies[2], "the model asked to look")
        assertEquals(listOf<AgentAction>(AgentAction.Tap(Target.Element(3))), phone.done)
    }

    @Test fun pointEndsTheOrderWithoutTouching() {
        val phone = ScriptPhone(screen, yes = true)
        val r = AgentLoop(client("""{"action":"home"}""", """{"action":"point","id":4,"say":"Ito ang Bluetooth"}"""), phone).run("buksan ang home at ituro ang bluetooth")
        assertTrue(r.ok); assertEquals("Ito ang Bluetooth", r.message)
        assertEquals(screen.elements[3].bounds, r.pointAt)
        assertEquals(listOf<AgentAction>(AgentAction.Home), phone.done)
    }

    @Test fun quickPointerReadsTagalogPointingOrders() {
        val home = Frame(FrameSource.SCREEN, 1000, 2000, null, listOf(
            UiElement(1, "Play Store", "TextView", Rect(100f, 1500f, 180f, 200f), clickable = true),
            UiElement(2, "Gmail", "TextView", Rect(400f, 1500f, 180f, 200f), clickable = true),
        ))
        for (q in listOf("ituro ang play store", "Pakituro ang Play Store", "ituro mo sa akin ang play store", "asan ang play store?"))
            assertEquals(1, com.tuc6.core.snap.FastPointer.pick(q, home)?.id, q)
    }

    @Test fun loopGivesUpOnRepeatsAndRefusals() {
        val phone = ScriptPhone(screen, yes = true)
        val r = AgentLoop(client("""{"action":"scroll","direction":"down"}"""), phone).run("find it")
        assertTrue(r.needsUser); assertEquals(2, phone.done.size)

        val p2 = ScriptPhone(screen, yes = true)
        val r2 = AgentLoop(client("""{"action":"type","id":3,"text":"secret"}"""), p2).run("log in")
        assertTrue(r2.needsUser); assertTrue(p2.done.isEmpty())
    }
}

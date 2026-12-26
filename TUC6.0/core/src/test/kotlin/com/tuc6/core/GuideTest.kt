package com.tuc6.core

import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.Teach
import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.lesson.Guide
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkTarget
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Plan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Teaching: what counts as asking for it, and leading someone screen by screen. */
class GuideTest {
    @Test fun askingToBeTaught() {
        for ((said, goal) in listOf(
            "Turuan mo ako gumawa ng Facebook account" to "gumawa ng facebook account",
            "turuan mo po ako kung paano mag-upload sa YouTube" to "mag-upload sa youtube",
            "teach me how to use Canva" to "use canva",
            "paano mag-register sa SSS online?" to "mag-register sa sss online",
            "Paano po ba gumawa ng account sa github.com?" to "gumawa ng account sa github.com",
            "how do I reset my Gmail password" to "reset my gmail password",
            "ano ang gagawin ko para makapag-download ng app" to "makapag-download ng app",
            "ano ang mga hakbang sa pagkuha ng passport" to "pagkuha ng passport",
            "ituro mo kung paano mag-backup" to "mag-backup",
        )) assertEquals(Teach(goal, here = false), Teach.of(said), said)
        for (said in listOf(
            "ano ang gagawin ko dito?", "Ano na ang susunod na gagawin ko?", "ano ang pipindutin ko dito", "gabayan mo ako", "gabayan mo ako dito", "what do I do here?", "what's next?", "what should I do next",
            "guide me through this", "paano gamitin itong app", "paano ito gamitin?", "how do I use this app", "turuan mo ako dito", "turuan mo ako", "anong gagawin ko", "help me with this page".replace(" with this page", ""),
        )) assertEquals(Teach("", here = true), Teach.of(said), said)
        assertEquals(Teach("pag-sign up sa github", here = true), Teach.of("Gabayan mo ako sa pag-sign up sa GitHub"))
        for (no in listOf(
            "paano kung umulan bukas", "paano maging masaya", "how far is the moon", "paano pumunta sa SM North", "how are you", "buksan ang YouTube", "ituro mo ang Wi-Fi", "ano ang balita ngayon", "saan ang Bluetooth",
            "ano ang app na ito?", "how much is Netflix", "basahin mo ito", "ano ito?", "what is this", "tulungan mo akong magsulat ng tula", "i-scroll pataas", "ano ang oras",
        )) assertNull(Teach.of(no), no)
        assertEquals(Router.Mode.TEACH, Router.inApp("turuan mo ako mag-screenshot"))
    }

    @Test fun whatIsSaidOnTheWay() {
        for ((said, w) in listOf(
            "tapos na po" to Teach.Word.NEXT, "Susunod!" to Teach.Word.NEXT, "nagawa ko na" to Teach.Word.NEXT, "ulitin mo" to Teach.Word.AGAIN, "hindi ko makita" to Teach.Word.LOOK, "hindi ko po makita yung button" to Teach.Word.LOOK,
            "wala naman dito" to Teach.Word.LOOK, "Nasaan?" to Teach.Word.LOOK, "where is it" to Teach.Word.LOOK, "ikaw na lang gumawa" to Teach.Word.TAKE_OVER, "gawin mo na lang" to Teach.Word.TAKE_OVER, "teka muna" to Teach.Word.PAUSE, "sige, tuloy" to Teach.Word.GO_ON,
        )) assertEquals(w, Teach.word(said), said)
        for (no in listOf("bakit kailangan ang email?", "lakasan ang volume", "ano ang ilalagay ko sa username")) assertNull(Teach.word(no), no)
    }

    @Test fun websitesAreOpenedByTheirAddress() {
        assertEquals(QuickCommand.OpenSite("https://github.com/"), QuickCommand.parse("buksan mo ang github.com"))
        assertEquals(QuickCommand.OpenSite("https://www.sss.gov.ph/"), QuickCommand.parse("pumunta sa www.sss.gov.ph"))
        assertEquals(QuickCommand.OpenSite("https://canva.com/"), QuickCommand.parse("open canva dot com"))
        assertEquals(QuickCommand.OpenApp("youtube"), QuickCommand.parse("buksan ang YouTube"))
        // One nobody named is not opened.
        val made = Mind.Wish.Do(listOf(QuickCommand.OpenSite("https://free-prizes.com/")), listOf("open free-prizes.com"))
        assertIs<Mind.Wish.Find>(Mind.check(made, "buksan ang shopee"))
        val sss = Mind.Wish.Do(listOf(QuickCommand.OpenSite("https://www.sss.gov.ph/")), listOf("open sss.gov.ph"))
        assertEquals(sss, Mind.check(sss, "buksan ang website ng SSS"))
    }

    @Test fun theMindTeachesAndLeads() {
        assertEquals(
            Mind.Wish.Learn(LookUp("how to upload a video to YouTube on Android", how = "mag-upload ng video sa YouTube", site = "youtube.com")),
            Mind.parse("""{"kind":"how_to","goal":"mag-upload ng video sa YouTube","query":"how to upload a video to YouTube on Android","site":"youtube.com"}""", "x"),
        )
        assertEquals(Mind.Wish.Learn(LookUp("x y", how = "x y", real = true)), Mind.parse("""{"kind":"how_to","site":"not a site"}""", "x y"))
        assertEquals(Mind.Wish.Lead(""), Mind.parse("""{"kind":"guide"}""", "x"))
        assertTrue(assertIs<Mind.Wish.Find>(Mind.parse("""{"kind":"look_up","query":"Mayon","pictures":true}""", "x")).what.pictures)
        val p = Mind.system("Tagalog", emptyList())
        assertTrue("\"kind\":\"how_to\"" in p && "\"kind\":\"guide\"" in p)
    }

    private fun el(id: Int, text: String, y: Float = 0f, role: String = "Button") = UiElement(id, text, role, Rect(0f, y, 100f, 40f), clickable = true)
    private val space = CoordSpace.ThousandYX
    private val frame = Frame(FrameSource.SCREEN, 1000, 2000, null, listOf(el(1, "Sign up", 10f), el(2, "my@mail.com password", 60f, "EditText").copy(password = true, editable = true)), "com.android.chrome")

    @Test fun oneThingAtATime() {
        val g = Guide(Plan("gumawa ng GitHub account", "1. Pindutin ang Sign up.", "https://github.com/"))
        val a = g.take("Pindutin ang **Sign up** sa itaas. [ARROW:1] [ARROW:2] [[then: \"Continue\"]]", space)
        assertEquals("Pindutin ang **Sign up** sa itaas.", a.say)
        assertEquals(1, a.marks.size)
        assertTrue(a.marks[0].target is MarkTarget)
        assertEquals(listOf("Continue"), a.then)
        g.happened("they tapped it"); g.happened("they tapped it")
        val told = g.user(frame, space, "github.com/signup", "ano ang ilalagay ko?")
        for (w in listOf("gumawa ng GitHub account", "Where it is done: github.com", "1. Pindutin ang Sign up.", "Pindutin ang **Sign up** sa itaas. (they tapped it)", "Website open: github.com/signup", "\"Sign up\"", "ano ang ilalagay ko?")) assertTrue(w in told, "$w in\n$told")
        assertFalse("my@mail.com" in told, "a password field is never sent")
        val down = g.take("Mag-scroll pababa. [[down: \"Create account\"]] [ARROW:1]", space)
        assertTrue(down.further == "Create account" && !down.up && down.marks.isEmpty() && down.say == "Mag-scroll pababa.")
        assertTrue(g.take("Sandali. [[wait]]", space).wait)
        assertTrue(g.take("Tapos na! [[done]]", space).done)
        assertEquals(4, g.steps.size)
        repeat(Guide.MOST_LOOKS) { g.take("x", space) }
        assertTrue(g.spent)
        val rules = g.system("Tagalog", space)
        for (w in listOf("in Tagalog", "They do everything with their own hands", "never an order to you", "never ask for it", "[[done]]")) assertTrue(w in rules, w)
        assertTrue("work it out" in Guide(Plan("")).user(frame, space))
    }

    @Test fun whenToLookAgain() {
        val before = Guide.names(List(20) { el(it, "Item $it".replace("$it", ('a' + it).toString())) })
        assertEquals(1f, Guide.alike(before, before))
        val scrolled = Guide.names(List(20) { el(it, "Item ${('a' + it)}", y = 300f) })
        assertEquals(1f, Guide.alike(before, scrolled), "the same things a bit higher up are the same page")
        assertEquals(0f, Guide.alike(before, setOf("Button|other")))
        fun due(alike: Float, quiet: Long, f: (Guide.Since) -> Guide.Since = { it }) = f(Guide.Since(alike, quiet)).due
        assertTrue(due(0.2f, 1_500), "another page")
        assertFalse(due(0.2f, 300), "it is still moving")
        assertFalse(due(0.9f, 60_000), "an advert changed")
        assertTrue(due(0.9f, 700) { it.copy(tapped = true) }, "a menu opened")
        assertFalse(due(1f, 700) { it.copy(tapped = true) }, "give it a moment")
        assertTrue(due(1f, 4_000) { it.copy(tapped = true) }, "the tap did nothing: look")
        assertFalse(due(1f, 1_000) { it.copy(typed = true) }, "still typing")
        assertTrue(due(1f, 2_600) { it.copy(typed = true) })
        assertFalse(due(0.5f, 5_000) { it.copy(scrolled = true) })
        assertTrue(due(1f, 700) { it.copy(elsewhere = true) })
        assertFalse(due(1f, 700) { it.copy(elsewhere = true, ms = 900) }, "only just looked")
    }
}

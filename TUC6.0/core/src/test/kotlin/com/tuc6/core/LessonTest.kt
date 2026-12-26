package com.tuc6.core

import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Teach
import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.web.Aim
import com.tuc6.core.web.Card
import com.tuc6.core.web.Draw
import com.tuc6.core.web.Extras
import com.tuc6.core.web.Lesson
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Pic
import com.tuc6.core.web.Rich
import com.tuc6.core.web.Spot
import com.tuc6.core.web.Writer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Answers that teach with pictures: arrows on them, and an explanation with each. */
class LessonTest {
    private val text = "Madali lang po ito.\n1. Buksan ang **github.com** at pindutin ang **Sign up**. [1]\n[[pic 2 | green \"Sign up\" button = Dito pumindot | menu icon = Buksan muna ito]]\n" +
        "2. I-type ang email.\n[[draw | GitHub sign-up page with an email box | email box = Dito ang email mo]]\n3. Sagutin ang tanong.\n\nAyan, tapos na po."

    @Test fun everyPictureHasItsWordsAndItsArrows() {
        val w = Lesson.wants(text, 3)
        assertEquals(listOf(1, -1), w.map { it.pic })
        assertEquals(listOf(Spot("green \"Sign up\" button", "Dito pumindot"), Spot("menu icon", "Buksan muna ito")), w[0].spots)
        assertEquals("1. Buksan ang github.com at pindutin ang Sign up.", w[0].words)
        assertEquals("GitHub sign-up page with an email box", w[1].scene); assertEquals("Dito ang email mo", w[1].spots.single().say)
        assertEquals("2. I-type ang email.", w[1].words)
        // A picture that is not on the sheet is looked for by what it should show; several bare ones are one each.
        assertEquals(-1, Lesson.wants("a\n[[pic 9 | x = y]]", 3).single().pic)
        assertEquals(listOf(2, 0), Lesson.wants("a\n[[pic 3, 1, 8]]", 3).map { it.pic })
    }

    @Test fun aFewWordsAreSearchedFor() {
        fun q(scene: String) = Lesson.search(Lesson.Want(0..1, -1, scene, emptyList(), "2. Luwagan ang mga turnilyo."))
        assertEquals(listOf("lug nuts wrench", "hand turning lug nuts car"), q("lug nuts wrench: a hand turning the lug nuts of a car wheel with a wrench"))
        assertEquals(listOf("GitHub sign-up page email box"), q("GitHub sign-up page with an email box"))
        assertEquals(listOf("heart"), q("heart: the heart")); assertEquals(listOf("2. Luwagan ang mga turnilyo."), q(""))
        // While it is written nothing is known but whole tags.
        assertTrue(Lesson.wants("1. a\n[[draw | lug nuts wren", 0).isEmpty())
    }

    @Test fun noStepStaysWithoutAPicture() {
        val whole = Lesson.complete(text)
        assertTrue("3. Sagutin ang tanong.\n[[draw]]\n\nAyan, tapos na po." in whole, whole)
        assertEquals(3, Lesson.wants(whole, 3).size); assertEquals("3. Sagutin ang tanong.", Lesson.wants(whole, 3)[2].words)
        assertEquals(whole, Lesson.complete(whole))
        assertEquals("Walang hakbang.\n- isa\n- dalawa", Lesson.complete("Walang hakbang.\n- isa\n- dalawa"))
        assertEquals("1. Una\n[[draw]]\n2. Pangalawa\n   dito pa rin\n[[draw]]", Lesson.complete("1. Una\n2. Pangalawa\n   dito pa rin"))
        assertTrue(Lesson.wants(Lesson.complete((1..20).joinToString("\n") { "$it. Hakbang" }), 0).size == Lesson.MOST_DRAWN)
    }

    @Test fun thePicturesStandBetweenTheWords() {
        val p = Rich.parts(text, 3, lesson = true)
        assertEquals(listOf("Words", "Shown", "Words", "Shown", "Words"), p.map { it::class.simpleName })
        assertEquals(1, (p[3] as Rich.Part.Shown).i)
        for (t in listOf("draw", "[[", "Dito pumindot", "email box")) assertTrue(t !in Rich.plain(text), Rich.plain(text))
        // While a tag is still being written nothing of it is seen.
        assertEquals("1. Buksan", Rich.shown("1. Buksan\n[[pic 2 | green \"Sign"))
        // Answers of before keep their rows of pictures.
        assertEquals(listOf(Rich.Part.Words("a"), Rich.Part.Pictures(listOf(2, 0))), Rich.parts("a\n[[pic 3, 1]]", 3))
    }

    @Test fun whatIsUnfinishedDoesNotStayForever() {
        val e = Extras(listOf(Pic("https://a.org/1.png")), lesson = true, cards = listOf(Card(), Card(Pic("https://a.org/1.png")), Card(state = Card.State.DRAWING)))
        assertEquals(listOf(Card.State.NONE, Card.State.DONE, Card.State.NONE), Extras.decode(e.encode()).settled().cards.map { it.state })
        assertEquals("https://a.org/1.png", Extras(e.pics, lesson = true).card(0, Lesson.Want(0..1, 0, "", emptyList(), "")).pic.url)
    }

    private val asks = listOf(Aim.Ask(1, "Pindutin ang Sign up", "", listOf(Spot("Sign up button", "Dito"), Spot("menu"))), Aim.Ask(2, "Ang email", "email page", listOf(Spot("email box"))))
    private val cells = mapOf(1 to Rect(0f, 100f, 400f, 300f), 2 to Rect(500f, 100f, 400f, 300f))

    @Test fun placesOnTheSheetBecomePlacesOnThePicture() {
        // Sheet 1000 x 500: the button at x 200..300, y 250..325 of it.
        val reply = "Here: ```json\n[{\"picture\":1,\"fits\":true,\"things\":[{\"thing\":1,\"box_2d\":[500,200,650,300]},{\"thing\":2,\"box_2d\":[500,600,650,700]}]},{\"picture\":2,\"fits\":false,\"things\":[]}, {\"picture\":7"
        val seen = Aim.read(reply, asks, CoordSpace.ThousandYX, 1000, 500, cells)
        val s = seen.getValue(1).spots[0]
        assertEquals(0.5f, s.x, 0.01f); assertEquals(0.5f, s.y, 0.01f); assertEquals(0.25f, s.w, 0.01f); assertEquals(0.25f, s.h, 0.01f); assertEquals("Dito", s.say)
        assertTrue(!seen.getValue(1).spots[1].placed, "a box on the picture beside it is no place on this one")
        assertTrue(!seen.getValue(2).fits && seen.size == 2)
        val rules = Aim.prompt(asks, CoordSpace.ThousandYX)
        for (w in listOf("Picture 2 explains: Ang email (it should show: email page)", "thing 1: Sign up button", "box_2d", "Never box something else")) assertTrue(w in rules, w)
        // The whole picture is no place to point at.
        assertTrue(!Aim.read("[{\"picture\":1,\"fits\":true,\"things\":[{\"thing\":1,\"box_2d\":[200,0,800,400]}]}]", asks, CoordSpace.ThousandYX, 1000, 500, cells).getValue(1).spots[0].placed)
    }

    @Test fun writtenWordsAreFoundByThePhoneItself() {
        fun line(id: Int, t: String, x: Float, y: Float) = UiElement(id, t, "Text", Rect(x, y, 100f, 20f), UiElement.Kind.OCR_LINE)
        val lines = listOf(line(1, "Sign up", 800f, 40f), line(2, "Sign in", 600f, 40f), line(3, "Sign up for the newsletter here", 100f, 500f))
        val none = Aim.byText(listOf(Spot("\"Sign up\" button at the top right", "Dito")), lines, 1000, 600).single()
        assertEquals(0.8f, none.x, 0.001f); assertEquals(0.1f, none.w, 0.001f)
        // A box right there is kept (it is the whole button); one elsewhere was wrong.
        val near = Spot("Sign up button", "Dito", 0.78f, 0.05f, 0.14f, 0.06f)
        assertEquals(near, Aim.byText(listOf(near), lines, 1000, 600).single())
        assertEquals(0.8f, Aim.byText(listOf(near.copy(x = 0.1f, y = 0.8f)), lines, 1000, 600).single().x, 0.001f)
        // Written twice: which one is meant is not for the reader to guess.
        assertTrue(!Aim.byText(listOf(Spot("Sign up")), lines + line(4, "Sign up", 50f, 300f), 1000, 600).single().placed)
    }

    private val svg = "<svg viewBox=\"0 0 400 300\"><rect width=\"400\" height=\"300\" fill=\"#07121f\"/><rect x=\"100\" y=\"90\" width=\"200\" height=\"60\" fill=\"#ffb300\"/><text x=\"120\" y=\"125\" fill=\"#fff\">Email</text></svg>"

    @Test fun aDrawingComesWithTheExactPlaces() {
        val reply = "=== 2\n$svg\nmark 100 90 200 60 = Dito ang email mo\n=== 5\n```svg\n$svg\n```\nmark: 0, 0, 400, 300 = lahat\n"
        val all = Draw.read(reply)
        assertEquals(setOf(2, 5), all.keys)
        val c = all.getValue(2)
        assertEquals(Spot("Dito ang email mo", "Dito ang email mo", 0.25f, 0.3f, 0.5f, 0.2f), c.spots.single().let { it.copy(h = Math.round(it.h * 100) / 100f) })
        assertTrue(c.pic.svg.startsWith("<svg") && c.pic.url.startsWith("drawn:") && c.there && c.state == Card.State.DONE)
        assertTrue(all.getValue(5).spots.isEmpty())
        // What is still being drawn waits.
        assertEquals(setOf(2), Draw.read(reply, coming = true).keys)
        assertTrue(Draw.read("=== 1\n<svg viewBox=\"0 0 400 300\"><rect").isEmpty())
        for (w in listOf("in Tagalog", "0 0 400 300", "No arrows")) assertTrue(w in Draw.system("Tagalog"), w)
        assertTrue("=== 3" in Draw.user("x", listOf(Draw.Ask(3, "I-type", "a page", listOf(Spot("box", "Dito"))))))
    }

    @Test fun aDrawingIsOnlyShapes() {
        val bad = svg.replace("<text", "<image href=\"https://evil.com/a.png\"/><script>alert(1)</script><style>@import url(https://evil.com)</style><foreignObject/><use href=\"https://evil.com#a\"/><circle cx=\"1\" cy=\"1\" r=\"1\" onclick=\"x()\" fill=\"url(https://evil.com/b)\"/><text")
        val clean = assertNotNull(Draw.clean("<!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///data/data/com.tuc6.app/files/memory.json\">]>$bad"))
        for (w in listOf("evil", "script", "style", "image", "foreign", "onclick", "ENTITY", "file:")) assertTrue(w !in clean.first, clean.first)
        assertTrue("viewBox=\"0 0 400 300\"" in clean.first && clean.second == 400f)
        assertTrue("linearGradient" in Draw.clean(svg.replace("<text", "<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"#fff\"/></linearGradient></defs><circle cx=\"9\" cy=\"9\" r=\"5\" fill=\"url(#g)\"/><text"))!!.first)
        assertNull(Draw.clean("<svg viewBox=\"0 0 400 300\"><text>only words</text></svg>")); assertNull(Draw.clean("no picture"))
    }

    @Test fun askingToBeTaughtWithPictures() {
        for ((said, topic) in listOf(
            "ipaliwanag mo ang photosynthesis na may mga larawan" to "photosynthesis",
            "Ituro mo sa akin ang mga parte ng puso gamit ang larawan" to "mga parte ng puso",
            "paano gumagana ang solar panel, may kasamang pictures at paliwanag" to "paano gumagana ang solar panel",
            "explain the water cycle with pictures and arrows" to "water cycle",
        )) assertEquals(LookUp(topic, explain = true), LookUp.of(said), said)
        assertEquals(LookUp("photosynthesis", explain = true, shots = 10), LookUp.of("ipaliwanag mo ang photosynthesis na may 10 larawan"))
        // These are something else.
        assertTrue(LookUp.of("ipakita mo ang larawan ng Bulkang Mayon")!!.pictures)
        for (no in listOf("mag-post ka na may larawan", "i-send mo kay Ana kasama ang larawan", "buksan mo ang gallery", "ano ang oras")) assertNull(LookUp.of(no)?.takeIf { it.explain }, no)
        // By hand or on a screen, it is taught; the words about pictures are not part of it.
        for ((said, goal) in listOf("paano magluto ng adobo" to "magluto ng adobo", "turuan mo ako magtali ng necktie na may mga larawan" to "magtali ng necktie", "how to tie a tie with pictures" to "tie a tie")) {
            assertEquals(Teach(goal, here = false), Teach.of(said), said); assertTrue(Teach.real(goal))
        }
        assertTrue(!Teach.real("gumawa ng Facebook account"))
    }

    @Test fun theBrainCanChooseALesson() {
        val e = Mind.parse("{\"kind\":\"explain\",\"topic\":\"mga parte ng puso\",\"query\":\"parts of the human heart diagram\"}", "ano ba ang mga parte ng puso") as Mind.Wish.Find
        assertTrue(e.what.explain && e.what.query == "parts of the human heart diagram" && e.what.more == listOf("mga parte ng puso"))
        val h = Mind.parse("{\"kind\":\"how_to\",\"goal\":\"magpalit ng gulong\",\"query\":\"how to change a flat tire\",\"screen\":false}", "na-flat ako") as Mind.Wish.Learn
        assertTrue(h.what.real)
        assertTrue(!(Mind.parse("{\"kind\":\"how_to\",\"goal\":\"mag-upload sa YouTube\",\"query\":\"upload youtube\"}", "x") as Mind.Wish.Learn).what.real)
    }

    @Test fun theWriterIsToldToTeachOnThePictures() {
        val how = Writer.system(LookUp("tie a tie", how = "magtali ng necktie", real = true), "Tagalog", 8)
        for (w in listOf("Every step has one picture", "[[draw |", "Dito pumindot", "at most six words, in Tagalog")) assertTrue(w in how, w)
        assertTrue("[[open" !in how && "[[open" in Writer.system(LookUp("x", how = "gumawa ng account"), "Tagalog", 0))
        assertTrue("Every part has one picture" in Writer.system(LookUp("heart", explain = true), "Tagalog", 0))
        val see = Writer.system(LookUp("Mayon", pictures = true, shots = 15), "Tagalog", 20)
        assertTrue("15 of them as they asked" in see && "explain this very picture" in see && "[[draw" !in see)
        assertTrue("explain what this picture shows" in Writer.system(LookUp("solar panel"), "Tagalog", 20))
    }
}

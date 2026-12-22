package com.tuc6.core

import com.tuc6.core.agent.ArrowIntent
import com.tuc6.core.agent.Depth
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.Sentences
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.read.PageText
import com.tuc6.core.read.ReadIntent
import com.tuc6.core.read.Reading
import com.tuc6.core.snap.Follow
import com.tuc6.core.vision.Shift
import com.tuc6.core.vision.ViewFollower
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadingTest {
    private val whole = Rect(0f, 0f, 1000f, 2000f)
    private var id = 0
    private fun node(t: String, y: Float, clickable: Boolean = false, password: Boolean = false, pkg: String = "app") =
        UiElement(++id, t, "TextView", Rect(40f, y, 900f, 60f), clickable = clickable, password = password, packageName = pkg)
    private fun line(t: String, x: Float, y: Float, w: Float = 400f, h: Float = 30f) = UiElement(++id, t, "Text", Rect(x, y, w, h), UiElement.Kind.OCR_LINE)

    @Test fun askingToReadIsUnderstood() {
        for (t in listOf("basahin mo ito", "Basahin mo nga ang nasa screen", "read this", "Read it to me please", "ano ang nakasulat dito?", "what does it say?", "pakibasa ito", "basahin mo ang article"))
            assertEquals(ReadIntent.Order(ReadIntent.What.SCREEN, false), ReadIntent.parse(t), t)
        for (t in listOf("basahin mo lahat", "read the whole page", "basahin mo ang buong article hanggang dulo", "read everything"))
            assertEquals(ReadIntent.Order(ReadIntent.What.SCREEN, true), ReadIntent.parse(t), t)
        assertEquals(ReadIntent.What.ANSWER, ReadIntent.parse("basahin mo ang sagot mo")?.what)
        for (t in listOf("basahin mo ang presyo", "read me a story", "basahan mo ako ng kwento", "buksan ang YouTube", "kumusta")) assertNull(ReadIntent.parse(t), t)
        assertEquals(Router.Mode.POINT, Router.inApp("basahin mo ang presyo")) // a question about the screen, never an order for the agent
        assertEquals(Router.Mode.POINT, Router.route("basahin mo ang presyo"))
        assertEquals(ReadIntent.Command.GO_ON, ReadIntent.command("Ituloy mo."))
        assertEquals(ReadIntent.Command.STOP, ReadIntent.command("tama na"))
        assertNull(ReadIntent.command("buksan ang Gmail"))
    }

    @Test fun anArticleIsReadWithoutItsButtons() {
        val parts = PageText.fromNodes(listOf(
            node("Share", 0f, clickable = true), node("Bagong tulay sa Cebu", 100f),
            node("Binuksan na ngayong araw ang bagong tulay na nag-uugnay sa dalawang bayan sa Cebu.", 200f),
            node("Like", 260f, clickable = true), node("Ayon sa mga residente, mas mabilis na ang biyahe nila papunta sa trabaho at paaralan.", 300f),
            node("hunter2", 400f, password = true), node("10:08", 0f, pkg = "com.android.systemui"), node("Home", 500f, clickable = true),
        ))
        assertEquals(listOf("Bagong tulay sa Cebu", "Binuksan na", "Ayon sa mga"), parts.map { p -> listOf("Bagong tulay sa Cebu", "Binuksan na", "Ayon sa mga").first { p.text.startsWith(it) } })
    }

    @Test fun aMenuIsReadLabelByLabelAndEachOnce() {
        val row = UiElement(++id, "Wi-Fi, PLDT Home", "LinearLayout", Rect(0f, 100f, 1000f, 100f), clickable = true)
        val parts = PageText.fromNodes(listOf(row, node("Wi-Fi", 110f), node("PLDT Home", 130f), node("Bluetooth", 300f, clickable = true)))
        assertEquals(listOf("Wi-Fi, PLDT Home", "Bluetooth"), parts.map { it.text })
    }

    @Test fun linesOffAPictureBecomeParagraphsAndColumns() {
        val parts = PageText.fromLines(listOf(
            line("Right one starts", 550f, 200f), line("Ang unang tala-", 50f, 200f), line("ta ay mahaba.", 50f, 236f), line("and ends.", 550f, 236f),
            line("Pangalawa ito.", 50f, 330f), line("TITLE OF THE PAGE", 50f, 60f, w = 900f),
        ))
        assertEquals(listOf("TITLE OF THE PAGE", "Ang unang talata ay mahaba.", "Pangalawa ito.", "Right one starts and ends."), parts.map { it.text })
        val receipt = PageText.fromLines(listOf(line("Rice", 50f, 200f, 80f), line("50.00", 800f, 201f, 80f), line("Eggs", 50f, 236f, 80f), line("90.00", 800f, 235f, 80f)))
        assertEquals("Rice 50.00 Eggs 90.00", receipt.single().text)
        assertTrue(PageText.poor(listOf(line("a b", 0f, 0f))))
    }

    @Test fun aVeryLongTextIsReadToTheEndInShortPieces() {
        val sentence = "Ito ay isang napakahabang pangungusap na walang tuldok, " // no full stop anywhere
        val long = sentence.repeat(200)
        val r = Reading(listOf(PageText.Part(long, whole), PageText.Part("Tapos na. The end.", whole)))
        assertTrue(generateSequence(r.current) { if (r.next()) r.current else null }.onEach { assertTrue(it.text.length <= 301) }.joinToString(" ") { it.text }.length > 10_000)
        assertEquals("The end.", Reading(listOf(PageText.Part("Tapos na. The end.", whole))).apply { next() }.current?.text)
    }

    @Test fun theNextPageGoesOnWithoutRepeating() {
        val r = Reading(listOf(PageText.Part("Una.", whole), PageText.Part("Ang talatang ito ay naputol sa gilid ng", whole)))
        while (r.next()) Unit
        val added = r.add(listOf(PageText.Part("Una.", whole), PageText.Part("Ang talatang ito ay naputol sa gilid ng screen kanina.", whole), PageText.Part("Bago ito.", whole)))
        assertEquals(2, added)
        assertEquals("screen kanina.", r.current?.text)
        assertEquals(0, r.add(listOf(PageText.Part("Bago ito.", whole))))
    }

    @Test fun eachParagraphGetsItsOwnVoice() {
        val r = Reading(listOf(PageText.Part("Maganda ang panahon ngayon.", whole), PageText.Part("The weather is nice today.", whole)))
        assertEquals(true, r.current?.filipino); r.next(); assertEquals(false, r.current?.filipino)
    }

    @Test fun aWholeAnswerIsSpokenNotOnlyItsFirstParagraph() {
        assertEquals(listOf("One.", "Two.", "Rice", "Egg", "Done."), Sentences().next("One. Two.\n\n- Rice\n- Egg\n\n---\n\nDone.", done = true))
    }

    @Test fun hardQuestionsGetAMomentOfThought() {
        assertTrue(Depth.hard("Bakit bughaw ang langit?")); assertTrue(Depth.hard("explain this to me"))
        assertTrue(!Depth.hard("kumusta ka")); assertTrue(!Depth.hard("ituro ang Wi-Fi"))
    }

    @Test fun arrowsGoWhenToldTo() {
        for (t in listOf("alisin mo na ang arrow", "clear the arrows", "tanggalin ang mga arrow", "Nakita ko na!", "remove the arrow please")) assertTrue(ArrowIntent.clears(t), t)
        for (t in listOf("alisin ang Facebook", "ituro ang arrow", "clear cache", "burahin ang message")) assertTrue(!ArrowIntent.clears(t), t)
    }

    @Test fun aTapOnTheWholePageIsNotATapOnTheMark() {
        val screen = Rect(0f, 0f, 1080f, 2400f)
        val marks = listOf(Rect(100f, 600f, 60f, 60f))
        assertEquals(-1, Follow.tapped(Rect(0f, 100f, 1080f, 2200f), marks, screen))
        assertEquals(0, Follow.tapped(Rect(0f, 560f, 1080f, 150f), marks, screen))
        val page = listOf("Wi-Fi", "Bluetooth", "Display", "Sound", "Battery").mapIndexed { i, t -> node(t, i * 100f) }
        val scrolled = page.drop(1).map { it.copy(bounds = it.bounds.copy(y = it.bounds.y - 100f)) }
        assertEquals(0f to -100f, Follow.near(Rect(500f, 210f, 40f, 40f), page, scrolled)) // a mark on a picture moves with its neighbours
        assertNull(Follow.near(Rect(500f, 210f, 40f, 40f), page, listOf(node("Inbox", 0f))))
        assertTrue(Follow.blind(page.take(2)) && !Follow.blind(page))
    }

    /** A made-up view, looked at from [ox], [oy]. */
    private fun view(ox: Float, oy: Float, light: Int = 0) = IntArray(Shift.W * Shift.H) { i ->
        val x = i % Shift.W + ox; val y = i / Shift.W + oy
        (128 + 50 * sin(x * 0.31f) * sin(y * 0.23f) + 40 * sin(x * 0.11f + y * 0.17f) + light).toInt().coerceIn(0, 255)
    }

    @Test fun rowsThatLookAlikeAreAllRead() {
        fun part(t: String, x: Float, y: Float) = PageText.Part(t, Rect(x, y, 200f, 40f))
        val menu = listOf("Coke" to "50.00", "Sprite" to "50.00", "Royal" to "60.00", "Pepsi" to "50.00", "Water" to "50.00", "Juice" to "50.00")
        fun page(from: Int, to: Int) = listOf(part("Menu", 20f, 40f)) + (from until to).flatMap { i -> listOf(part(menu[i].first, 20f, 100f + (i - from) * 100), part(menu[i].second, 600f, 100f + (i - from) * 100)) } + part("Order now", 20f, 900f)
        val r = Reading(page(0, 3))
        assertEquals(6, r.add(page(2, 6))) // one row over; "Menu" and "Order now" stay where they are
        assertEquals(0, r.add(page(2, 6)))
        val read = generateSequence(r.current) { if (r.next()) r.current else null }.map { it.text }.toList()
        assertEquals(6, read.count { it.startsWith("50.00") || it.startsWith("60.00") }, "$read")
        assertEquals(1, read.count { it.startsWith("Menu") })
        val alike = Reading(listOf(part("Number one of the story is right here", 0f, 0f)))
        assertEquals(1, alike.add(listOf(part("Number two of the story is right here", 0f, 300f))))
    }

    @Test fun aLongPanAddsUpAndComesBack() {
        val f = ViewFollower(view(0f, 0f))
        for (i in 1..20) f.next(view(i * 1.5f, 0f))
        assertEquals(-30f, f.dx * Shift.W, 1.5f)
        for (i in 19 downTo 0) f.next(view(i * 1.5f, 0f))
        assertEquals(0f, f.dx * Shift.W, 1.5f)
        repeat(3) { f.next(IntArray(Shift.W * Shift.H) { i -> (i * 7919 + it) % 256 }) }
        assertEquals(3, f.lost)
    }

    @Test fun theArrowStaysOnThingsWhenTheCameraMoves() {
        val m = Shift.between(view(0f, 0f), view(3f, -2f, light = 12)) // the camera went right and up, so things went left and down
        assertTrue(m.sure && abs(m.dx * Shift.W + 3f) < 0.6f && abs(m.dy * Shift.H - 2f) < 0.6f, "$m")
        assertEquals(0f, Shift.between(view(0f, 0f), view(0f, 0f)).dx, 0.01f)
        assertTrue(!Shift.between(view(0f, 0f), IntArray(Shift.W * Shift.H) { (it * 7919) % 256 }).sure) // another view altogether
    }
}

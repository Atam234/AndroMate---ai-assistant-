package com.tuc6.core

import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Motion
import com.tuc6.core.agent.Now
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.YesNo
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.Drift
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MindTest {
    @Test fun everythingTheModelIsToldThePhoneCanDoIsUnderstood() {
        val not = Mind.CAN.filter { QuickCommand.parse(it) == null }
        assertTrue(not.isEmpty(), "told to the model but not understood: $not")
        assertEquals(QuickCommand.Scroll(Motion(Direction.UP)), QuickCommand.parse("scroll up"))
    }

    @Test fun repliesBecomeWishes() {
        val two = assertIs<Mind.Wish.Do>(Mind.parse("""{"kind":"do","orders":["turn on wifi","open YouTube"]}""", "x"))
        assertEquals(2, two.orders.size)
        assertEquals(Mind.Wish.Stop, Mind.parse("""{"kind":"do","orders":["stop"]}""", "x"))
        assertEquals(Mind.Wish.Stop, Mind.parse("""{"kind":"stop"}""", "x"))
        assertEquals(Mind.Wish.Show("Bluetooth"), Mind.parse("```json\n{\"kind\":\"show\",\"thing\":\"Bluetooth\"}\n```", "x"))
        assertIs<Mind.Wish.Work>(Mind.parse("""{"kind":"work","goal":"open Shopee and look for a phone case"}""", "x"))
        // Work the phone can do by itself needs no steps.
        assertIs<Mind.Wish.Do>(Mind.parse("""{"kind":"work","goal":"scroll up"}""", "x"))
        // One order it does not know: all of it is work.
        assertIs<Mind.Wish.Work>(Mind.parse("""{"kind":"do","orders":["open YouTube","dance on the table"]}""", "x"))
        for (bad in listOf("", "I think so", "{}", """{"kind":"do","orders":[]}""", """{"kind":"show"}""", """{"kind":"sing"}""")) assertNull(Mind.parse(bad, "x"), bad)
    }

    @Test fun theUsersOwnWordsCountForMore() {
        val down = Mind.Wish.Do(listOf(QuickCommand.Scroll(Motion(Direction.DOWN))), listOf("scroll down"))
        val fixed = assertIs<Mind.Wish.Do>(Mind.check(down, "yung screen paki pataas nga"))
        assertEquals(Direction.UP, (fixed.orders[0] as QuickCommand.Scroll).motion.direction)
        // "Hindi pababa": the word named is the one not wanted.
        assertEquals(down, Mind.check(down, "hindi pataas"))
        // Being asked where something is never opens or taps it.
        assertIs<Mind.Wish.See>(Mind.check(Mind.Wish.Work("tap the Play Store"), "ituro mo ang play store"))
        assertIs<Mind.Wish.See>(Mind.check(Mind.Wish.Do(listOf(assertNotNull(QuickCommand.parse("open YouTube"))), listOf("open YouTube")), "nasaan ang youtube"))
    }

    @Test fun onlyUnclearWordsAreWorthAsking() {
        assertFalse(Mind.worthAsking("nasaan ang bluetooth", Router.Mode.POINT, Now()))
        assertFalse(Mind.worthAsking("ano ang capital ng France?", Router.Mode.CHAT, Now()))
        assertFalse(Mind.worthAsking("salamat jarvis", Router.Mode.CHAT, Now()))
        assertTrue(Mind.worthAsking("ang dilim ng screen", Router.Mode.CHAT, Now()))
        assertTrue(Mind.worthAsking("order mo ako ng pagkain", Router.Mode.DO, Now()))
        assertTrue(Mind.worthAsking("hanapin mo sa listahan ang pulang sapatos at pindutin mo", Router.Mode.CHAT, Now()))
    }

    @Test fun thePromptSaysWhatIsGoingOn() {
        val p = Mind.prompt("yung isa pa", Now("scrolling down without stopping", "com.facebook.katana", listOf("open facebook" to "Opened Facebook.")), listOf("Facebook", "Bad\nName"))
        for (w in listOf("scrolling down without stopping", "com.facebook.katana", "open facebook", "Opened Facebook.", "Bad Name", "yung isa pa")) assertTrue(w in p, w)
        assertTrue("whisper" in Mind.prompt("x", Now(), emptyList(), whispered = true))
    }

    @Test fun yesAndNo() {
        for (y in listOf("oo", "Oo.", "sige na", "yes", "Yes, do it!", "gawin mo na po")) assertEquals(true, YesNo.of(y), y)
        for (n in listOf("hindi", "Huwag po", "no", "don't", "stop", "tama na")) assertEquals(false, YesNo.of(n), n)
        for (x in listOf("oo pero mamaya", "yes the other one", "ano yan", "sige buksan ang youtube", "")) assertNull(YesNo.of(x), x)
    }

    private fun el(id: Int, text: String, y: Float, x: Float = 0f) = UiElement(id, text, "TextView", Rect(x, y, x + 100, y + 40))

    @Test fun driftSaysWhichWayThePageWent() {
        val before = listOf(el(1, "Search bar", 0f), el(2, "Ana", 400f), el(3, "Ben", 600f), el(4, "Cora", 800f))
        fun by(d: Float) = listOf(el(1, "Search bar", 0f), el(2, "Ana", 400f + d), el(3, "Ben", 600f + d), el(9, "Dan", 900f))
        assertEquals(Direction.DOWN, Drift.of(before, by(-300f)))
        assertEquals(Direction.UP, Drift.of(before, by(300f)))
        assertNull(Drift.of(before, by(0f)))
        assertTrue(Drift.moved(before, by(-300f)))
        assertFalse(Drift.moved(before, before.map { if (it.id == 1) it.copy(text = "10:42") else it })) // only a clock
        assertNull(Drift.of(before, listOf(el(1, "Search bar", 0f), el(7, "Zed", 10f))))
    }
}

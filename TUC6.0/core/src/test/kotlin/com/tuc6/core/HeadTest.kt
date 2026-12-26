package com.tuc6.core

import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import com.tuc6.core.snap.HeadSpot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.tuc6.core.agent.Halt
import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Own
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Sound

/** The chat head: where it rests, and the words that turn it on and off. */
class HeadTest {
    private val room = Rect(0f, 80f, 1080f, 2200f)
    private val size = 140f

    @Test fun restsAgainstASideAndStaysOnTheScreen() {
        assertEquals(Pt(1080f - 140f + 28f, 80f + 2060f * 0.5f), HeadSpot(true, 0.5f).at(room, size, 28f))
        assertEquals(Pt(-28f, 80f), HeadSpot(false, -3f).at(room, size, 28f))
        // Turned round, it is as far down as before.
        val wide = Rect(0f, 0f, 2280f, 1000f)
        assertEquals(Pt(2280f - 140f, 860f * 0.5f), HeadSpot(true, 0.5f).at(wide, size))
    }

    @Test fun letGoItGoesWhereItWasThrown() {
        assertEquals(HeadSpot(false, 0.5f), HeadSpot.dropped(300f, 80f + 70f + 1030f, 0f, 0f, room, size))
        assertEquals(true, HeadSpot.dropped(300f, 900f, 4000f, 0f, room, size).right)
        assertEquals(1f, HeadSpot.dropped(900f, 2150f, 0f, 3000f, room, size).down)
        assertTrue(HeadSpot.over(540f, 2000f, Pt(500f, 1980f), 60f) && !HeadSpot.over(700f, 2000f, Pt(500f, 1980f), 60f))
    }

    @Test fun movesOffWhatIsPointedAt() {
        val at = HeadSpot(true, 0.5f)
        val button = Rect(900f, 1050f, 180f, 160f)
        val moved = at.clearOf(listOf(button), room, size, 12f)
        val p = moved.at(room, size)
        assertNull(button.intersect(Rect(p.x, p.y, size, size)))
        assertTrue(moved.right && kotlin.math.abs(moved.down - 0.5f) < 0.15f, "$moved")
        // Not in the way: it stays. A whole column on its side: across. Everything: it stays.
        assertEquals(at, at.clearOf(listOf(Rect(100f, 300f, 200f, 100f)), room, size, 12f))
        assertEquals(HeadSpot(false, 0.5f), at.clearOf(listOf(Rect(800f, 0f, 280f, 2400f)), room, size, 12f))
        assertEquals(at, at.clearOf(listOf(Rect(0f, 0f, 1080f, 2400f)), room, size, 12f))
    }

    private val on = QuickCommand.Mine(Own.HEAD)
    private val off = QuickCommand.Mine(Own.HEAD, on = false)
    private fun wrong(cases: List<String>, want: Any?, got: (String) -> Any?) = cases.filter { got(it) != want }.map { "$it -> ${got(it)}" }

    @Test fun turnedOnAndOffByWords() {
        val ons = listOf(
            "i-on ang bubble", "I-on mo ang bubble po", "buksan ang bubble", "buksan mo ang floating bubble", "bubble on", "bubble", "chat head on", "turn on the chat head", "turn on TUC bubble", "open chathead", "ilabas mo ang bubble", "ipakita ang bubble",
            "show the bubble", "ibalik mo ang bubble", "gusto ko ng floating bubble", "lagyan mo ng bubble", "buksan ang chat bubble", "i-on ang lumulutang na bilog", "paki-on ang bubble", "enable floating chat", "buksan ang bubble ni jarvis", "buksan ang babol",
        )
        assertEquals(emptyList(), wrong(ons, on, QuickCommand::parse))
        val offs = listOf(
            "patayin ang bubble", "i-off ang bubble", "i-off mo na ang bubble", "bubble off", "alisin ang bubble", "alisin mo na ang bubble", "tanggalin mo ang floating bubble", "itago ang bubble", "hide the bubble", "remove the chat head", "turn off TUC bubble",
            "isara ang bubble", "close the bubble", "patayin ang chat head", "ayoko na ng bubble", "pakitanggal ang bubble", "pakialis ng bubble", "chat head off", "alisin ang lumulutang na button",
        )
        assertEquals(emptyList(), wrong(offs, off, QuickCommand::parse))
        // It is no "stop" of what goes on.
        assertEquals(emptyList(), wrong(offs, null, Halt::parse))
        assertTrue(offs.none(Halt::meant))
    }

    @Test fun otherBubblesAreNotThis() {
        val others = listOf("nasaan ang bubble", "ituro ang bubble", "show me the bubble", "open bubble shooter", "buksan ang bubble shooter", "maglaro ng bubble shooter", "ano ang bubble", "huwag mong alisin ang bubble", "i-search ang bubble tea", "alisin ang arrow", "buksan ang messenger", "gusto ko ng milk tea")
        assertEquals(emptyList(), others.map { it to QuickCommand.parse(it) }.filter { it.second is QuickCommand.Mine })
        // Nor does it take the name of an app from anyone.
        val names = Hearing.Names(listOf("ChatGPT", "Messenger", "TUC6.0", "Bubble Shooter", "Chrome"))
        for (how in Sound.How.entries) for (t in listOf("buksan ang chatgpt", "buksan ang chat gpt", "open bubble shooter", "open messenger"))
            assertTrue(QuickCommand.parse(Hearing.repair(t, names, how)) is QuickCommand.OpenApp, "$how $t -> ${Hearing.repair(t, names, how)}")
        assertTrue("turn off TUC bubble" in Mind.system("Tagalog", emptyList()))
    }
}

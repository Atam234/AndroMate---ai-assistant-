package com.tuc6.core

import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.Halt
import com.tuc6.core.agent.Motion
import com.tuc6.core.agent.Motion.Far
import com.tuc6.core.agent.QuickCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Up is up and stop is stop, in every way people say it. */
class MotionTest {
    private fun way(said: String, last: Motion? = null) = (QuickCommand.parse(said, last) as? QuickCommand.Scroll)?.motion

    @Test fun upIsUpAndDownIsDown() {
        for (s in listOf(
            "i-scroll pataas", "I-scroll mo pataas", "iscroll pataas po", "scroll pataas", "mag-scroll ka pataas", "mag scroll ka naman pataas", "i scroll mo paitaas", "scroll up", "Scroll up please.",
            "pataas", "Pataas naman", "pataas po", "up", "umakyat ka", "akyat", "i-scroll mo ang screen pataas", "paki-scroll pataas", "pakiscroll pataas", "iskrol pataas", "iskul pataas", "scrawl up",
            "hindi, pataas", "Hindi pababa, pataas!", "pataas, hindi pababa", "huwag pababa, pataas", "sabi ko pataas", "no, scroll up", "mali, i-scroll pataas", "i-scroll mo sa taas", "scroll up again", "pwede bang i-scroll pataas",
            "scroll mo pataas yung page", "go up", "i-scroll mo na pataas ngayon",
        )) assertEquals(Direction.UP, way(s)?.direction, s)
        for (s in listOf(
            "i-scroll pababa", "scroll down", "pababa", "bumaba ka", "down", "i-scroll mo pa pababa", "mag-scroll ka", "i-scroll mo", "scroll", "i-scroll papapa", "hindi pataas, pababa", "scroll mo pababa yung feed", "i-scroll mo sa baba",
        )) assertEquals(Direction.DOWN, way(s)?.direction, s)
        assertEquals(Direction.LEFT, way("i-scroll pakaliwa")?.direction)
        assertEquals(Direction.RIGHT, way("scroll to the right")?.direction)
    }

    @Test fun aPlainOrderIsOnePage() {
        for (s in listOf("i-scroll pataas", "scroll down", "pababa", "scroll")) assertEquals(Far.PAGE to 1, way(s)!!.let { it.far to it.times }, s)
    }

    /** "Swipe up" is about the finger: it shows what is further down. */
    @Test fun aSwipeIsTheFingersWay() {
        assertEquals(Direction.DOWN, way("swipe up")?.direction)
        assertEquals(Direction.UP, way("i-swipe mo pababa")?.direction)
        assertEquals(Direction.RIGHT, way("swipe left")?.direction)
    }

    @Test fun howFar() {
        assertEquals(Far.LITTLE, way("i-scroll pataas ng konti")?.far)
        assertEquals(Far.LITTLE, way("scroll down a little bit")?.far)
        assertEquals(Far.LITTLE, way("konti pa", Motion(Direction.UP))?.far)
        for (s in listOf("scroll to the top", "bumalik sa taas", "balik sa itaas", "i-scroll mo hanggang sa pinakataas", "go back to the top", "scroll up to the top", "i-scroll pataas hanggang dulo", "punta sa umpisa", "scroll all the way up to the top"))
            assertEquals(Direction.UP to Far.END, way(s)?.let { it.direction to it.far }, s)
        for (s in listOf("i-scroll hanggang dulo", "scroll to the bottom", "hanggang sa pinakababa i-scroll mo", "i-scroll pababa hanggang sa baba", "punta sa dulo ng page pababa"))
            assertEquals(Direction.DOWN to Far.END, way(s)?.let { it.direction to it.far }, s)
        assertEquals(3, way("i-scroll pababa ng tatlong beses")?.times)
        assertEquals(2, way("scroll up twice")?.times)
        assertEquals(5, way("scroll down 5 pages")?.times)
        for (s in listOf("tuloy-tuloy na scroll pababa", "keep scrolling down", "i-scroll pababa nang walang tigil", "auto scroll", "i-scroll mo pababa hanggang sabihin kong stop", "mag-scroll ka nang tuloy tuloy", "scroll down until I say stop", "scroll down without stopping"))
            assertEquals(Direction.DOWN to Far.KEEP, way(s)?.let { it.direction to it.far }, s)
    }

    @Test fun untilSomethingShows() {
        assertEquals("bluetooth", way("i-scroll pababa hanggang makita mo ang Bluetooth")?.until)
        assertEquals("battery", way("scroll down until you see Battery")?.until)
        assertEquals("about phone", way("i-scroll mo pababa hanggang sa About phone")?.until)
    }

    /** After a scroll a word is enough. */
    @Test fun goingOnFromTheLastOne() {
        val up = Motion(Direction.UP)
        for (s in listOf("pa", "isa pa", "ulit", "more", "again", "konti pa")) assertEquals(Direction.UP, way(s, up)?.direction, s)
        assertEquals(Direction.DOWN, way("sobra", up)?.direction)
        assertEquals(Far.LITTLE, way("sobra na", up)?.far)
        assertEquals(Direction.DOWN, way("ibaba mo", up)?.direction)
        val on = Motion(Direction.DOWN, Far.KEEP)
        assertEquals(Motion(Direction.DOWN, Far.KEEP, pace = Motion.Pace.FAST), way("bilisan mo", on))
        assertEquals(Motion(Direction.DOWN, Far.KEEP, pace = Motion.Pace.SLOW), way("bagalan mo naman", on))
        assertEquals(Motion(Direction.UP, Far.KEEP), way("pataas naman", on))
    }

    @Test fun itsOwnWordsMeanTheSame() {
        for (m in listOf(Motion(Direction.UP), Motion(Direction.DOWN, Far.KEEP), Motion(Direction.UP, Far.END), Motion(Direction.LEFT, Far.LITTLE), Motion(Direction.DOWN, times = 3), Motion(Direction.UP, Far.KEEP, until = "wi-fi")))
            assertEquals(m, way(m.order()), m.order())
    }

    @Test fun otherOrdersAreNotScrolls() {
        for (s in listOf(
            "itaas ang volume", "ibaba ang volume", "taasan ang tunog", "taasan", "ibaba", "go back", "bumalik", "right", "home", "next", "play", "paano mag-scroll", "buksan ang YouTube at i-scroll pababa",
            "taas ng presyo", "ano ang nasa baba", "ituro ang nasa taas", "school", "isa", "simulan", "turn left at the corner", "pa", "ulit", "tuloy", "i-on ang auto rotate", "scroll sa Facebook at i-like",
        )) assertNull(way(s), s)
        assertNull(way("go back", Motion(Direction.UP)))
        assertNull(way("right", Motion(Direction.UP)))
        assertEquals(QuickCommand.Volume(QuickCommand.Change.DOWN), QuickCommand.parse("ibaba"))
        assertEquals(QuickCommand.Volume(QuickCommand.Change.UP), QuickCommand.parse("taasan ang volume", Motion(Direction.UP)))
    }

    @Test fun stopIsStop() {
        for (s in listOf(
            "stop", "Stop!", "stop na", "stop mo na po", "Jarvis stop", "istop mo", "i-stop mo na yan", "tigil", "tumigil ka", "tumigil ka na nga", "itigil mo na", "tama na", "tama na po yan", "hinto", "huminto ka", "ihinto mo",
            "stop stop stop", "sabi ko stop", "stop scrolling", "itigil ang pag-scroll", "itigil mo ang pag-scroll pababa", "stop scrolling down", "huwag ka nang mag-scroll", "wag mo nang i-scroll", "don't scroll", "huwag kang mag-scroll pababa",
            "cancel", "i-cancel mo", "wag na", "huwag na lang", "huwag mo nang ituloy", "enough", "never mind", "stop it now", "stop na sabi ko", "awat na", "stap", "istap",
        )) { assertEquals(Halt(), Halt.parse(s), s); assertEquals(QuickCommand.Stop, QuickCommand.parse(s), s) }
    }

    @Test fun stopAndThenSomethingElse() {
        assertEquals(Direction.UP, way(Halt.parse("stop, i-scroll pataas")!!.then)?.direction)
        assertEquals(Direction.UP, way(Halt.parse("tigil! pataas")!!.then)?.direction)
        assertEquals(QuickCommand.OpenApp("youtube"), QuickCommand.parse(Halt.parse("tama na, buksan mo ang YouTube")!!.then))
        assertNull(QuickCommand.parse("stop, i-scroll pataas")?.takeIf { it == QuickCommand.Stop })
    }

    @Test fun notEveryStopIsForTuc() {
        for (s in listOf("stop the music", "itigil ang kanta", "stop the alarm", "i-scroll pababa nang walang tigil", "huwag kang titigil", "don't stop", "cancel my appointment", "bus stop", "i-scroll hanggang sabihin kong stop", "saan ang bus stop", "buksan ang YouTube"))
            assertNull(Halt.parse(s), s)
        assertEquals(QuickCommand.Media(QuickCommand.MediaKey.PAUSE), QuickCommand.parse("stop the music"))
        // In the middle of something, a stop among misheard words counts too.
        for (s in listOf("eh di stop mo yung ano", "stop chervis ano ba", "teka", "sandali lang", "wait")) assertTrue(Halt.meant(s), s)
        for (s in listOf("stop the music", "walang tigil", "pataas", "buksan ang YouTube", "mag-set ka ng timer tapos stop")) assertFalse(Halt.meant(s), s)
    }

    @Test fun writtenApartItIsStillOneWord() {
        for (t in listOf("i scroll pataas", "paki scroll pataas po", "mag scroll ka pataas", "paki i scroll mo pataas", "pag scroll pataas")) assertEquals(Direction.UP, Motion.parse(t)?.direction, t)
        for (t in listOf("wag ka na mag scroll", "huwag ka nang mag scroll pababa", "stop mo na ang pag scroll", "wag mo na i scroll")) assertEquals(Halt(), Halt.parse(t), t)
    }
}

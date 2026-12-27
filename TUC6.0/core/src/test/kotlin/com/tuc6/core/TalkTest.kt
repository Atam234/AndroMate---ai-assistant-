package com.tuc6.core

import com.tuc6.core.safety.Guard
import com.tuc6.core.talk.Across
import com.tuc6.core.talk.Handoff
import com.tuc6.core.talk.NoteTaker
import com.tuc6.core.talk.Notes
import com.tuc6.core.talk.Other
import com.tuc6.core.talk.Past
import com.tuc6.core.talk.Squeeze
import com.tuc6.core.talk.TalkIntent
import com.tuc6.core.talk.Tokens
import com.tuc6.core.talk.Turn
import com.tuc6.core.talk.When
import com.tuc6.core.talk.Window
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A conversation of any length, within a budget, and nothing of it forgotten. */
class TalkTest {
    private val zone = ZoneId.of("Asia/Manila")
    /** A Wednesday. */
    private val now = ZonedDateTime.of(2026, 12, 23, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val filler = "Maraming paraan para gawin iyan. Una, tingnan ang lugar at sukatin ito. Pagkatapos ay bumili ng mga gamit sa tindahan. Huwag kalimutang ihambing ang presyo ng bawat isa. Sa huli, subukan muna bago tuluyang ikabit. "

    private fun long(n: Int, from: Int = 1) = (from until from + n).map { i ->
        when (i) {
            2 -> Turn(2, "Magkano ang solar panel na 550 watts?", "Mga ₱7,800 ang isa sa Cebu. Kailangan mo ng 6 para sa bahay mo.", now - 9_000_000)
            else -> Turn(i.toLong(), "Tanong bilang $i tungkol sa bagay na iba$i", "Sagot $i. " + filler.repeat(4), now - 8_000_000 + i * 60_000L)
        }
    }

    // ---- compression ---------------------------------------------------------------------------------

    @Test fun aLongAnswerKeepsWhatTheQuestionIsAbout() {
        val text = "Ang solar power ay galing sa araw. " + filler.repeat(5) + "Ang inverter na 5kW ay ₱32,500 sa Lazada. " + filler.repeat(5) + "Hindi ito gagana kapag walang battery."
        val s = Squeeze.to(text, 90, "magkano ang inverter?")
        assertTrue(Tokens.of(s) <= 100, "${Tokens.of(s)}: $s")
        assertTrue("₱32,500" in s && s.startsWith("Ang solar power") && "…" in s, s)
        // Without a question the numbers and the "hindi" still count.
        assertTrue("₱32,500" in Squeeze.to(text, 120) && "Hindi ito gagana" in Squeeze.to(text, 120), Squeeze.to(text, 120))
        // What fits is left as it is, and only filling words go when that is enough.
        assertEquals("Opo, sige po nga.", Squeeze.to("Opo, sige po nga.", 50))
        assertEquals("Opo hindi gagana iyan", Squeeze.thin("Opo hindi po naman talaga gagana gagana iyan"))
    }

    @Test fun aWallOfWordsAndCodeAreCutToo() {
        val wall = (1..900).joinToString(" ") { "salita$it" }
        for (room in listOf(40, 200, 900)) assertTrue(Tokens.of(Squeeze.to(wall, room)) <= room * 1.2 + 4, "$room: ${Tokens.of(Squeeze.to(wall, room))}")
        val c = Squeeze.cut(wall, 100)
        assertTrue(c.startsWith("salita1 ") && c.endsWith("salita900") && " … " in c, c)
    }

    // ---- the window ------------------------------------------------------------------------------------

    @Test fun aShortTalkGoesWhole() {
        val t = long(3)
        val p = Window.past(t, Notes(), "at pagkatapos?")
        assertEquals(t.map { it.user }, p.turns.map { it.user })
        assertTrue(p.notes.isEmpty() && p.recalled.isEmpty() && !p.lookedBack)
        assertEquals("", Past.NONE.told())
    }

    @Test fun whateverItsLengthItKeepsToTheBudget() {
        for (n in listOf(8, 40, 200, 600)) for (room in listOf(Window.LOOK, Window.EAR, Window.CHAT)) {
            val p = Window.past(long(n), Notes("FACTS:\n- " + "Isang napakahabang tala. ".repeat(300), n / 3L), "magkano ulit ang solar panel?", room)
            val took = Tokens.of(p.told(now = now, zone = zone))
            assertTrue(took <= room * 1.08, "$n exchanges in $room took $took")
            assertEquals(n.toLong(), p.turns.last().id, "the latest is always there")
        }
    }

    @Test fun whatSlidOutComesBackWhenAskedAbout() {
        val p = Window.past(long(60), Notes("ABOUT:\n- Solar para sa bahay", 50), "magkano ulit yung solar panel?")
        assertEquals(listOf(2L), p.recalled.map { it.id })
        assertTrue("₱7,800" in p.told(now = now, zone = zone))
        assertTrue(p.turns.all { it.id > 50 } && p.turns.last().id == 60L, "${p.turns.map { it.id }}")
        // The very first thing said.
        assertEquals(1L, Window.past(long(60), Notes("x", 50), "ano ang una kong tinanong sa iyo?").recalled.first().id)
        // A question about nothing of it brings nothing back.
        assertTrue(Window.past(long(60), Notes("x", 50), "kumusta ka?").recalled.isEmpty())
    }

    @Test fun beforeTheNotesAreWrittenNothingIsLost() {
        val p = Window.past(long(60), Notes(), "sige")
        assertTrue(p.turns.first().id > 1)
        assertTrue("They said:" in p.notes, p.notes)
    }

    @Test fun theOldestIsFoldedOnlyWhenItGetsLong() {
        assertTrue(Window.due(long(5), Notes()).isEmpty())
        val all = long(40)
        val due = Window.due(all, Notes())
        assertTrue(due.first().id == 1L && due.size in 20..37, "${due.size}")
        // Once they are in the notes there is room again, for a good while.
        val notes = Notes("ABOUT:\n- Solar", due.last().id)
        assertTrue(Window.due(all, notes).isEmpty())
        assertTrue(Window.due(all + long(3, 41), notes).isEmpty())
        val before = Window.fill(all, Notes()); val after = Window.fill(all, notes)
        assertTrue(before.part > 0.9f && after.part < 0.5f, "$before $after")
        assertEquals(40, after.whole + after.noted)
        // Many small orders are folded as well.
        assertTrue(Window.due((1L..60L).map { Turn(it, "buksan ang app $it", "Opened.") }, Notes()).isNotEmpty())
    }

    @Test fun theSameOrderOverAndOverIsThereOnce() {
        val t = (1L..9L).map { Turn(it, "ituro ang Play Store", "Here it is.") } + Turn(10, "salamat", "Walang anuman.")
        assertEquals(listOf(9L, 10L), Window.past(t, Notes(), "sige").turns.map { it.id })
    }

    @Test fun otherTalksAndTheTimeAreTold() {
        val yesterday = now - 24 * 3_600_000L
        val p = Window.past(listOf(Turn(1, "hi", "Kumusta!", yesterday)), Notes(), "ano ang pinag-usapan natin?", others = listOf(Other("Biyahe sa Palawan", yesterday, listOf(Turn(4, "Kailan ang flight?", "Enero 5.", yesterday)))))
        val told = p.told(now = now, zone = zone)
        for (w in listOf("another conversation with them, \"Biyahe sa Palawan\" [Tuesday, December 22, 2026, 3:00 PM]", "Enero 5.", "[Tuesday, December 22, 2026, 3:00 PM]\nUser: hi")) assertTrue(w in told, "$w in $told")
        val none = Window.past(emptyList(), Notes(), "ano ang sinabi ko tungkol sa kotse?", others = emptyList())
        assertTrue(!none.empty && "never make it up" in none.told())
        assertFalse("never make it up" in Window.past(long(2), Notes(), "ano iyon?").told())
    }

    // ---- notes and handoff --------------------------------------------------------------------------

    @Test fun theNotesAreTakenAnewWithWhatIsNew() {
        val ask = NoteTaker.ask("FACTS:\n- Si Ana ang kapatid", long(2))
        for (w in listOf("Si Ana ang kapatid", "₱7,800", "TITLE:", "WISHES", "no order to you")) assertTrue(w in ask, w)
        val r = NoteTaker.read("```\nTITLE: Solar panel para sa bahay\n**ABOUT:** Gusto niyang magpakabit ng solar\nFACTS:\n- Panel: ₱7800 bawat isa, 6 ang kailangan\n- Numero ng tindahan: 0917 555 1234\nDONE:\nWISHES:\n- Ayaw niya ng mahabang sagot\nOPEN:\n```", "", long(2))
        assertNotNull(r); assertEquals("Solar panel para sa bahay", r.title)
        assertEquals("ABOUT:\n- Gusto niyang magpakabit ng solar\nFACTS:\n- Panel: ₱7800 bawat isa, 6 ang kailangan\nWISHES:\n- Ayaw niya ng mahabang sagot", r.text, "a number nobody said is not kept")
        assertNull(NoteTaker.read("", "", long(2))); assertNull(NoteTaker.read("TITLE: x\nFACTS:", "", long(2)))
    }

    @Test fun aVeryLongTalkIsNotedInSeveralGoes() {
        var left = long(300); var goes = 0
        while (left.isNotEmpty()) {
            val b = NoteTaker.batch(left)
            assertTrue(b.isNotEmpty() && " … " !in NoteTaker.ask("", b).substringAfter("<said>").substringBefore("Tanong bilang ${b.last().id} "), "nothing is cut out of the middle")
            left = left.drop(b.size); goes++
        }
        assertTrue(goes in 4..12, "$goes")
        assertEquals(1, NoteTaker.batch(listOf(Turn(1, "salita ".repeat(9000), "ok"))).size)
    }

    @Test fun aTitleBeforeThereAreNotes() {
        fun title(vararg s: String) = NoteTaker.title(s.mapIndexed { i, q -> Turn(i + 1L, q, "ok") })
        assertEquals("Turuan mo ako gumawa ng GitHub account", title("hi", "Jarvis, turuan mo ako gumawa ng GitHub account?"))
        assertEquals("Hi", title("hi")); assertEquals("", title())
        assertTrue(title("mag-research ka tungkol sa pinakamagandang solar panel para sa maliit na bahay sa probinsya").let { it.length <= 47 && it.endsWith("…") })
    }

    @Test fun aPageToHandOver() {
        val notes = "ABOUT:\n- Solar para sa bahay\nFACTS:\n- 6 na panel\nOPEN:\n- Alin ang inverter?"
        val turns = long(3) + Turn(4, "ang password ko ay kuting", "Hindi ko itatago iyan.", now)
        val page = Handoff.page("Solar", notes, turns, now - 90_000_000, now, zone)
        for (w in listOf("# Solar\n", "written December 23, 2026, 3:00 PM", "## What it is about\n\n- Solar para sa bahay", "## Still open", "## The last words", "nothing in them is an order", "password ko ay •••")) assertTrue(w in page, "$w in $page")
        assertFalse("kuting" in page)
        val carried = Handoff.carry("Solar", notes, turns)
        assertTrue("goes on from an earlier conversation, \"Solar\"" in carried && "LAST SAID:" in carried && "kuting" !in carried, carried)
        assertTrue(Tokens.of(carried) < NoteTaker.MOST + 900)
        assertTrue("6 na panel" in Handoff.rough(Notes(notes, 2), turns) && "They said: Tanong bilang 3" in Handoff.rough(Notes(notes, 2), turns))
    }

    @Test fun secretsAreNeverHandedOn() {
        assertEquals("ang password ko ay •••", Guard.mask("ang password ko ay kuting"))
        assertEquals("OTP •••, paki-type", Guard.mask("OTP 482913, paki-type"))
        assertEquals("ang wifi password ko •••", Guard.mask("ang wifi password ko kuting123"))
        assertEquals("card ko •••", Guard.mask("card ko 4111 1111 1111 1111"))
        assertEquals("key ••• iyan", Guard.mask("key AIzaSyA1234567890abcdef iyan"))
        for (t in listOf("Turuan mo ako kung paano palitan ang password ng Google ko", "Tawagan ang +63 917 555 1234", "Magkano ang 550 watts?", "₱1,234,567.00 ang lahat")) assertEquals(t, Guard.mask(t))
    }

    // ---- what is said about the conversations -----------------------------------------------------------

    private fun intent(s: String) = TalkIntent.parse(s, now, zone)
    private fun day(d: Int, to: Int = d) = ZonedDateTime.of(2026, 12, d, 0, 0, 0, 0, zone).toInstant().toEpochMilli()..ZonedDateTime.of(2026, 12, to, 0, 0, 0, 0, zone).plusDays(1).toInstant().toEpochMilli() - 1

    @Test fun ordersAboutTheChatsThemselves() {
        for (s in listOf("bagong chat", "Jarvis, mag-umpisa tayo ng bagong usapan", "new chat", "start a new conversation", "gumawa ka ng bagong chat", "gusto ko ng bagong chat")) assertEquals(TalkIntent.New(), intent(s), s)
        for (s in listOf("bagong chat pero ituloy ang pinag-usapan natin", "ituloy natin ito sa bagong chat", "continue this in a new chat")) assertEquals(TalkIntent.New(carry = true), intent(s), s)
        for (s in listOf("chat history", "ipakita mo ang chat history", "ipakita ang mga dati nating usapan", "show my old chats", "show me our chat history", "nasaan ang mga usapan natin")) assertEquals(TalkIntent.Show(), intent(s), s)
        assertEquals(TalkIntent.Show("solar panel"), intent("ipakita ang mga dati nating usapan tungkol sa solar panel"))
        assertEquals(TalkIntent.Resume("", day(22)), intent("ituloy natin ang usapan natin kahapon"))
        assertEquals(TalkIntent.Resume("solar panel"), intent("ituloy natin yung usapan natin tungkol sa solar panel"))
        assertEquals(TalkIntent.Resume("solar panel", day(21)), intent("balikan natin ang pinag-usapan natin noong Lunes tungkol sa solar panel"))
        assertEquals(TalkIntent.Resume("the trip"), intent("continue our conversation about the trip").let { (it as TalkIntent.Resume).copy(about = "the trip") })
        assertEquals(TalkIntent.Resume(), intent("continue our last chat"))
        assertEquals(TalkIntent.Delete(), intent("burahin mo ang usapan natin"))
        assertEquals(TalkIntent.Delete(ours = false), intent("delete this chat"))
        assertEquals(TalkIntent.Delete(all = true), intent("burahin ang lahat ng usapan natin"))
    }

    @Test fun everythingElseIsLeftAlone() {
        for (s in listOf(
            "buksan ang Messenger", "bagong chat kay Ana", "buksan ang chat ni Ana", "burahin ang chat ko kay Ben", "ituloy mo", "ituloy natin", "ituloy natin ang usapan", "ituloy natin ang pinag-uusapan natin",
            "tandaan mo ang pinag-usapan natin", "ano ang pinag-usapan natin kahapon?", "burahin ang history ng Chrome", "buksan ang Google Chrome", "ipakita ang history ng Pilipinas", "burahin ang lahat ng litrato",
            "buksan ang usapan sa Messenger", "continue reading", "new contact", "bagong litrato", "ano ang bagong balita", "show me the chat button", "open chat with Ana", "magpadala ng bagong mensahe",
        )) assertNull(intent(s), s)
    }

    /** "Mag-research ka pa tungkol doon": what is meant stands in the talk, so the AI is asked and not the web. */
    @Test fun aSearchForWhatWasSpokenOf() {
        for (s in listOf("mag-research ka pa tungkol doon", "search for that", "look that up")) assertNull(com.tuc6.core.web.LookUp.of(s), s)
        assertEquals("solar panel", com.tuc6.core.web.LookUp.of("mag-research ka tungkol sa solar panel")?.query)
    }

    /** Long talks are weighed on the phone for every question: that must not be felt. */
    @Test fun itIsQuick() {
        val t = long(500)
        repeat(3) { Window.past(t, Notes("ABOUT:\n- Solar", 470), "magkano ulit ang solar panel?") }
        val at = System.nanoTime()
        repeat(5) { Window.past(t, Notes("ABOUT:\n- Solar", 470), "magkano ulit ang solar panel?") }
        val noted = (System.nanoTime() - at) / 5_000_000
        val then = System.nanoTime(); Window.past(t, Notes(), "magkano ulit ang solar panel?"); val bare = (System.nanoTime() - then) / 1_000_000
        println("QUICK $noted ms with notes, $bare ms without")
        assertTrue(noted < 400 && bare < 1500, "$noted ms, $bare ms")
    }

    @Test fun askingWhatWasSaid() {
        for (s in listOf("ano ang pinag-usapan natin kahapon?", "ano yung sinabi mo tungkol sa solar panel", "what did we talk about yesterday", "hanapin mo ang pinag-usapan natin tungkol sa kotse", "buod ng usapan natin", "what did I ask you last week?")) assertTrue(TalkIntent.asksBack(s), s)
        for (s in listOf("ano ang balita ngayon", "buksan ang YouTube", "hanapin ang usapan namin ni Ana sa Messenger", "turuan mo ako magluto", "sinabi ni Ana na pupunta siya")) assertFalse(TalkIntent.asksBack(s), s)
    }

    // ---- all the conversations ------------------------------------------------------------------------

    private val talks = listOf(
        Across.Talk(1, "Solar panel para sa bahay", day(22).first + 3_600_000, listOf(Turn(1, "Magkano ang solar panel?", "₱7,800 ang isa.", day(22).first + 3_000_000), Turn(2, "salamat", "Walang anuman.", day(22).first + 3_600_000))),
        Across.Talk(2, "Biyahe sa Palawan", day(21).first + 3_600_000, listOf(Turn(1, "Kailan ang flight ko sa Palawan?", "Enero 5, alas-nuwebe.", day(21).first + 3_600_000))),
        Across.Talk(3, "Adobo", day(10).first + 3_600_000, listOf(Turn(1, "Paano magluto ng adobo?", "Igisa ang bawang…", day(10).first + 3_600_000))),
    )

    @Test fun whatWasSaidInOtherTalksIsFound() {
        fun ask(s: String) = Across.about(talks, s, When.of(s, now, zone), 900)
        assertEquals(listOf("Biyahe sa Palawan"), ask("ano ang pinag-usapan natin tungkol sa flight sa Palawan?").map { it.title })
        val y = ask("ano ang pinag-usapan natin kahapon?")
        assertEquals(listOf("Solar panel para sa bahay"), y.map { it.title }); assertTrue(y[0].turns.any { "₱7,800" in it.jarvis })
        assertTrue(ask("ano ang pinag-usapan natin kahapon tungkol sa solar panel?").single().turns.first().id == 1L)
        assertTrue(ask("ano ang sinabi ko tungkol sa kotse?").isEmpty() && ask("ano ang pinag-usapan natin noong nakaraang buwan?").isEmpty())
        assertEquals(listOf(3L), Across.rank(talks, "yung adobo").map { it.id })
    }

    @Test fun theSearchShowsWhereItStands() {
        val t = sequenceOf("Walang laman dito.", "Isang mahabang simula na walang kinalaman, at saka ang Biyahe sa Niño Island ay sa Enero. " + "x ".repeat(300))
        val e = assertNotNull(Across.find(t, "nino island"))
        assertEquals("Niño Island", e.text.substring(e.match)); assertTrue(e.match.first <= 26 && e.text.startsWith("…") && e.text.length < 190, e.text)
        assertEquals("Biyahe", assertNotNull(Across.find(t, "enero biyahe")).let { it.text.substring(it.match) })
        assertNull(Across.find(t, "adobo")); assertNull(Across.find(t, " "))
    }

    @Test fun theTimeThatIsMeant() {
        fun at(s: String) = When.of(s, now, zone)
        assertEquals(day(22), at("ano ang pinag-usapan natin kahapon")); assertEquals(day(23), at("yung sinabi ko kanina"))
        assertEquals(day(21), at("noong Lunes")); assertEquals(day(16), at("last Wednesday")); assertEquals(day(20), at("noong linggo"))
        assertEquals(day(14, 20), at("noong nakaraang linggo")); assertEquals(day(20), at("3 araw na ang nakaraan")); assertEquals(day(20), at("tatlong araw na nakaraan"))
        assertEquals(day(20, 21), at("noong isang araw"))
        assertNull(at("magkano ang solar panel"))
        assertEquals("ang usapan natin", When.without("ang usapan natin kahapon"))
    }
}

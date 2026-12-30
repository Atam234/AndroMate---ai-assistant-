package com.tuc6.core

import com.tuc6.core.hear.Biquad
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.KnownOrders
import com.tuc6.core.hear.NoiseFloor
import com.tuc6.core.hear.Sound.How
import com.tuc6.core.hear.Tape
import com.tuc6.core.hear.TwoEars
import com.tuc6.core.hear.TwoEars.Ear
import com.tuc6.core.hear.TwoEars.Verdict
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Ako yung naririnig kahit whisper ang boses ko": a soft voice is noticed, and what was only half heard is still understood. */
class SoftVoiceTest {
    private val rnd = Random(7)
    private val hush = Biquad.lowPass(2500f)

    /** [ms] of a room, whose noise swings by [swing], with a soft voice in it: nearly all of it below 500 Hz. */
    private fun room(ms: Int, voice: Double = 0.0, swing: Double = 0.0) = ShortArray(ms * 16) { i ->
        val t = i / 16000.0
        val syllable = maxOf(0.0, sin(2 * PI * 3.5 * t) + 0.4)
        val said = (1..3).sumOf { sin(2 * PI * 130 * it * t) / it } * voice * syllable
        ((hush.next((rnd.nextGaussian() * 0.0011).toFloat()) * (1 + swing * sin(2 * PI * 0.7 * t)) + said) * 32767).toInt().toShort()
    }

    private fun run(e: Endpointer, vararg parts: ShortArray): Endpointer {
        val all = parts.reduce { a, b -> a + b }; var i = 0
        while (i + 640 <= all.size && e.state != Endpointer.State.DONE && e.state != Endpointer.State.NOTHING) { e.add(all.copyOfRange(i, i + 640)); i += 640 }
        return e
    }

    @Test fun aSoftLowVoiceIsNoticed() {
        val e = run(Endpointer(), room(1000), room(1500, voice = 0.0012), room(2500))
        assertEquals(Endpointer.State.DONE, e.state)
        assertFalse(e.unsure)
        // Also right after TUC's own chime, which says nothing about how loud the room is.
        val chime = ShortArray(300 * 16) { (sin(2 * PI * 1200 * it / 16000) * 6000).toInt().toShort() }
        val after = run(Endpointer().apply { ignore(350) }, chime, room(500), room(1500, voice = 0.0012), room(2500))
        assertEquals(Endpointer.State.DONE, after.state); assertFalse(after.unsure)
    }

    @Test fun aFanThatTurnsIsNoVoice() {
        assertEquals(Endpointer.State.NOTHING, run(Endpointer(), room(7000, swing = 0.25)).state)
        assertEquals(Endpointer.State.NOTHING, run(Endpointer(), room(7000)).state)
    }

    /** Six seconds and nothing sure, but something was there: the ears get to hear it before anyone says "I did not hear you". */
    @Test fun somethingFaintIsKeptForTheEars() {
        val tape = Tape(); val all = room(1500) + room(300, voice = 0.0009) + room(6000); var i = 0
        while (i + 640 <= all.size && tape.add(all.copyOfRange(i, i + 640), 640)) i += 640
        var got: ShortArray? = null; tape.whenOver { got = it }
        assertTrue(tape.unsure)
        val ms = assertNotNull(got).size / 16
        assertTrue(ms in 700..2200, "$ms")
    }

    /** A train goes by: once no more words come of it, whoever writes them down ends the order. */
    @Test fun soundWithoutWordsDoesNotKeepAnOrderOpen() {
        val tape = Tape(NoiseFloor().also { it.add(-54f, 20) }); val loud = ShortArray(40 * 16) { (rnd.nextGaussian() * 2500).toInt().toShort() }
        repeat(50) { assertTrue(tape.add(loud, loud.size)) }
        assertTrue(tape.speaking)
        tape.enough()
        assertFalse(tape.add(loud, loud.size))
        var got: ShortArray? = null; tape.whenOver { got = it }
        assertNotNull(got)
    }

    private val names = Hearing.Names(apps = listOf("Facebook", "YouTube", "Google", "GCash", "Play Store", "Messenger", "Loklok", "Shopee", "TikTok", "Chrome"), people = listOf("Nanay"))
    private fun known(vararg heard: String, how: How = How.VOICE) = KnownOrders.nearest(heard.toList(), names, how)?.takeIf { it.sure }?.text

    /** Written down like this by the real ears from soft and whispered orders (docs/wake-eval.md). */
    @Test fun halfHeardOrdersAreKnownByTheirSound() {
        assertEquals("patayin ang wifi", known("matainamaibai", "by", how = How.WHISPER))
        assertEquals("hinaan ang volume", known("inaan am bolium"))
        assertEquals("buksan ang Messenger", known("buksan an mesen er", "books and aunt messenger"))
        assertEquals("mag-screenshot ka", known("mariskrinchat ka", "martis gringatka"))
        assertEquals("what time is it", known("waitaim is", "what time is it"))
        assertEquals("buksan ang live", known("buksan ang laiv"))
        // Either ear is enough.
        assertEquals("open Facebook", known("opan pesbuk"))
        assertEquals("open Facebook", known("", "open facebook"))
    }

    @Test fun otherTalkIsNoOrder() {
        for (t in listOf("nawalan ako ng kapatid", "katunbas ng kalahati", "kumusta ka na", "ano ang kapital ng hapon", "nasaan ang basurahan", "so i must not find our", "a", "", "ang ganda ng panahon"))
            assertNull(known(t), t)
        // One short word sounds like many: "ptx" is no "pataas".
        assertNull(known("ptx", "be this", how = How.WHISPER)); assertNull(known("scobe", how = How.WHISPER))
        assertEquals("pataas", known("pataas")); assertEquals("tigil", known("tigil"))
    }

    /** Closing is not opening, and is not done on a mere likeness. */
    @Test fun closingAnAppIsNotTakenForOpeningIt() {
        val g = KnownOrders.nearest(listOf("izara an facbook"), names)!!
        assertEquals("isara ang Facebook", g.text); assertFalse(g.sure)
    }

    private fun judge(line: String?, phone: String?, quick: String?, how: How = How.VOICE) = TwoEars.judge(
        line, phone, how, clear = { com.tuc6.core.agent.QuickCommand.parse(Hearing.repair(it, names, how)) != null }, sound = { !Hearing.doubtful(it, names) && !Hearing.unsure(it, names, how) },
        quick = quick, known = { KnownOrders.nearest(it, names, how)?.takeIf { g -> g.sure }?.text },
    )

    @Test fun theQuickEarCountsOnlyWithTheOthersOrAsAKnownOrder() {
        // Known by its sound, and no need to wait for the line in the cloud.
        assertEquals(Verdict.Go("open Facebook", Ear.KNOWN), judge(null, null, "open facebook"))
        assertEquals(Verdict.Go("patayin ang wifi", Ear.KNOWN), judge("matay na", "matainamaibai", "by", How.WHISPER))
        // A question both wrote the same is certain, whispered or not.
        assertEquals(Verdict.Go("what is the capital of Japan", Ear.LINE, both = true), judge("what is the capital of Japan", null, "what is the capital of japan", How.WHISPER))
        // It wrote "call him up" for "volume up": nobody is called, and the order is found.
        assertEquals(Verdict.Go("volume up", Ear.KNOWN), judge(null, null, "call him up"))
        assertEquals(Verdict.Wait, judge(null, null, "call mama now"))
        // What the line understood is not overruled, and what the quick ear made of Tagalog is not passed on.
        assertEquals(Verdict.Go("kumusta ang panahon sa Baguio", Ear.LINE), judge("kumusta ang panahon sa Baguio", null, "open google"))
        assertEquals(Verdict.Listen("anong kapal"), judge("", "anong kapal", "and no couple", How.WHISPER))
    }
}

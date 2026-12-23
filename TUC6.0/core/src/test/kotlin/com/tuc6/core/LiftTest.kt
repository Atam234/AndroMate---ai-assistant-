package com.tuc6.core

import com.tuc6.core.hear.Lift
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A soft order has to arrive loud, whatever happened just before it. */
class LiftTest {
    private val rnd = Random(3)
    private fun tone(ms: Int, hz: Double, amp: Double) = ShortArray(ms * 16) { (sin(2 * PI * hz * it / 16000) * amp * 32767).toInt().toShort() }
    private fun hush(ms: Int, amp: Double = 0.0004) = ShortArray(ms * 16) { ((rnd.nextDouble() * 2 - 1) * amp * 32767).toInt().toShort() }
    private fun db(x: ShortArray, fromMs: Int, toMs: Int): Double { var s = 0.0; for (i in fromMs * 16 until toMs * 16) s += (x[i] / 32768.0).let { it * it }; return 20 * log10(sqrt(s / ((toMs - fromMs) * 16)) + 1e-9) }
    private fun lifted(x: ShortArray, most: Float = 150f) = x.copyOf().also { Lift(most).process(it) }

    @Test fun aQuietVoiceArrivesLoud() {
        val x = hush(300) + tone(600, 300.0, 0.004) // -51 dB
        assertTrue(db(lifted(x), 400, 900) in -20.0..-10.0, db(lifted(x), 400, 900).toString())
    }

    @Test fun aTapJustBeforeDoesNotMakeItSoft() {
        val tap = ShortArray(15 * 16) { ((rnd.nextDouble() * 2 - 1) * 0.6 * 32767).toInt().toShort() }
        val with = lifted(hush(300) + tap + hush(80) + tone(600, 300.0, 0.004))
        assertTrue(db(with, 500, 900) > -22.0, db(with, 500, 900).toString())
    }

    @Test fun aRumbleIsNotTheVoice() {
        val voice = hush(300) + tone(600, 300.0, 0.004)
        val low = tone(900, 40.0, 0.02)
        val with = lifted(ShortArray(voice.size) { (voice[it] + low[it]).toShort() })
        assertTrue(db(with, 500, 900) > -24.0, db(with, 500, 900).toString())
    }

    @Test fun aVoiceThatSinksIsLiftedAgain() {
        val said = hush(200) + tone(500, 300.0, 0.05) + tone(700, 300.0, 0.005) // 20 dB softer at the end
        val x = lifted(said)
        val old = FloatArray(said.size) { said[it] / 32768f }.also { com.tuc6.core.wake.Agc().process(it) }.let { f -> ShortArray(f.size) { (f[it] * 32767).toInt().toShort() } }
        fun drop(y: ShortArray) = db(y, 400, 700) - db(y, 1100, 1400)
        assertTrue(drop(x) < 11 && drop(old) > 14, "${drop(x)} ${drop(old)}")
    }

    @Test fun aLoudVoiceStaysAndNothingIsCutOff() {
        val x = tone(800, 300.0, 0.7); val y = lifted(x)
        assertTrue(abs(db(y, 300, 800) - db(x, 300, 800)) < 2.0)
        assertTrue(lifted(hush(300) + tone(300, 300.0, 0.95)).all { abs(it.toInt()) <= 32767 })
    }

    @Test fun theHushStaysBelowAVoiceAndTheRecordingStaysAsItWas() {
        // A fan's room, -50 dB: it may not come up as if someone spoke.
        val room = hush(1000, amp = 0.0055)
        val before = room.copyOf(); val y = Lift.all(room, db(room, 0, 1000).toFloat())
        assertContentEquals(before, room)
        assertTrue(db(y, 500, 1000) < -24.0, db(y, 500, 1000).toString())
        assertEquals(150f, Lift.mostIn(-110f)); assertEquals(12f, Lift.mostIn(-40f)); assertEquals(31.6f, Lift.mostIn(-72f), 0.1f)
    }

    @Test fun inPiecesItIsTheSameAsAtOnce() {
        val x = hush(300) + tone(500, 300.0, 0.004); val once = lifted(x); val l = Lift(150f)
        val parts = (0 until x.size step 1600).flatMap { i -> x.copyOfRange(i, minOf(x.size, i + 1600)).also { l.process(it) }.toList() }.toShortArray()
        assertContentEquals(once, parts)
    }
}

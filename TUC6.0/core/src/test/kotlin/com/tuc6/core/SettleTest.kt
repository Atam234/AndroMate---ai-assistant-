package com.tuc6.core

import com.tuc6.core.agent.Settle
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettleTest {
    private fun el(text: String, x: Float, y: Float) = UiElement(0, text, "TextView", Rect(x, y, 100f, 40f))

    @Test fun signatureIgnoresClocksNudgesAndOrder() {
        val a = Settle.signature(listOf(el("Wi-Fi", 10f, 100f), el("12:41", 900f, 5f)))
        val b = Settle.signature(listOf(el("12:42", 902f, 6f), el("Wi-Fi", 12f, 101f)))
        assertEquals(a, b)
        assertTrue(a != Settle.signature(listOf(el("Bluetooth", 10f, 100f))))
    }

    /** A fake clock: each look takes the interval; the screen is the list of signatures in turn. */
    private fun watch(vararg screens: String): Settle.Result {
        var t = 0L
        var i = 0
        val w = Settle.Watcher(grab = { screens.getOrElse(i++) { screens.last() } }, now = { t }, sleep = { t += it })
        return w.waitAfter("before")
    }

    @Test fun endsAsSoonAsTheNewScreenHoldsStill() {
        val r = watch("before", "loading", "page", "page")
        assertTrue(r.changed && r.settled)
        assertEquals(480, r.ms) // four looks of 120 ms, not a fixed second and a half
    }

    @Test fun aTapThatChangesNothingGivesUpEarly() {
        val r = watch("before")
        assertFalse(r.changed)
        assertTrue(r.ms in 500..620, "gave up after ${r.ms} ms")
    }

    @Test fun aScreenThatKeepsMovingStopsAtTheCap() {
        var t = 0L
        var n = 0
        val r = Settle.Watcher(grab = { "frame${n++}" }, now = { t }, sleep = { t += it }).waitAfter("before")
        assertTrue(r.changed && !r.settled)
        assertTrue(r.ms in 1500..1620)
    }
}

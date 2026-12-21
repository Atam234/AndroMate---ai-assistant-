package com.tuc6.core

import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.Follow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FollowTest {
    private fun el(text: String, x: Float, y: Float, w: Float = 300f, h: Float = 60f, role: String = "TextView") =
        UiElement(0, text, role, Rect(x, y, w, h))

    @Test fun anArrowOnBluetoothStaysOnBluetoothWhenTheListScrolls() {
        val before = listOf(el("Wi-Fi", 0f, 300f), el("Bluetooth", 0f, 400f), el("Airplane mode", 0f, 500f))
        val anchor = assertNotNull(Follow.anchor(Rect(10f, 405f, 280f, 50f), before))
        assertEquals("Bluetooth", anchor.text)
        // Scrolled up 250 px: Bluetooth is now near the top, another row took its old place.
        val after = listOf(el("Bluetooth", 0f, 150f), el("Airplane mode", 0f, 250f), el("Hotspot", 0f, 400f))
        val now = assertNotNull(Follow.find(anchor, after))
        assertEquals(-250f, Follow.shift(anchor.rect, now).second)
    }

    @Test fun twoRowsWithTheSameNamePickTheOneNearest() {
        val anchor = Follow.Anchor("On", "Switch", Rect(800f, 400f, 100f, 60f))
        val now = Follow.find(anchor, listOf(el("On", 800f, 120f, 100f, 60f, "Switch"), el("On", 800f, 380f, 100f, 60f, "Switch")))
        assertEquals(380f, now?.y)
    }

    @Test fun aMarkOnPixelsOnlyHasNoAnchorAndAGoneTargetIsNotFound() {
        assertNull(Follow.anchor(Rect(10f, 900f, 50f, 50f), listOf(el("Wi-Fi", 0f, 300f))))
        assertNull(Follow.find(Follow.Anchor("Wi-Fi", "TextView", Rect(0f, 300f, 300f, 60f)), listOf(el("Display", 0f, 300f))))
        assertEquals(0f to -40f, Follow.median(listOf(0f to -40f, 2f to -40f, -1f to -38f)))
    }

    @Test fun tappingTheRowAroundAMarkedLabelCountsAsTappingIt() {
        val marks = listOf(Rect(40f, 410f, 200f, 40f), Rect(40f, 610f, 200f, 40f))
        assertEquals(1, Follow.tapped(Rect(0f, 590f, 1080f, 80f), marks))
        assertEquals(-1, Follow.tapped(Rect(0f, 1500f, 1080f, 80f), marks))
    }
}

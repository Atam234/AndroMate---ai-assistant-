package com.tuc6.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList

/** A long list in a stand-in app that really moves when it is asked to. */
class MovingList(private val service: AccessibilityService) {
    /** The first row on the screen, of [ROWS]. */
    @Volatile var top = 20
    /** Each turn of the page: the row on top after it. */
    val turns = CopyOnWriteArrayList<Int>()
    /** This app only knows "forward" and "backward". */
    var old = false
    /** What the rows say; every one of them is different. */
    var names: (Int) -> String = { "Row number $it" }

    /** Starts over at the row [at]. */
    fun from(at: Int) { top = at; show(); turns.clear() }

    /** It offers only the ways it can still go, as Android's own lists do. */
    fun show() {
        val root = AccessibilityNodeInfo.obtain().apply { className = "androidx.recyclerview.widget.RecyclerView"; packageName = "com.shop"; isVisibleToUser = true; setBoundsInScreen(SCREEN) }
        val up = if (old) AccessibilityAction.ACTION_SCROLL_BACKWARD else AccessibilityAction.ACTION_SCROLL_UP
        val down = if (old) AccessibilityAction.ACTION_SCROLL_FORWARD else AccessibilityAction.ACTION_SCROLL_DOWN
        if (top > 0) root.addAction(up)
        if (top < ROWS - SHOWN) root.addAction(down)
        shadowOf(root).setOnPerformActionListener { a, _ ->
            val by = when (a) { up.id -> -PAGE; down.id -> PAGE; else -> return@setOnPerformActionListener false }
            top = (top + by).coerceIn(0, ROWS - SHOWN); turns += top; show(); true
        }
        for (i in 0 until SHOWN) shadowOf(root).addChild(AccessibilityNodeInfo.obtain().apply {
            text = names(top + i); className = "android.widget.TextView"; packageName = "com.shop"; isVisibleToUser = true; isEnabled = true; isClickable = true
            setBoundsInScreen(Rect(60, 200 + i * 220, 1100, 320 + i * 220))
        })
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).apply { setType(AccessibilityWindowInfo.TYPE_APPLICATION); setRoot(root); setActive(true); setBoundsInScreen(SCREEN) }
        shadowOf(service).setWindows(listOf(w))
    }

    companion object {
        val SCREEN = Rect(0, 0, 1233, 2673)
        const val ROWS = 200
        const val SHOWN = 10
        const val PAGE = 8
    }
}

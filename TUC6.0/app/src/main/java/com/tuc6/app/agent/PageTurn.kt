package com.tuc6.app.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import com.tuc6.app.access.ScreenEyes
import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.Settle
import com.tuc6.core.agent.opposite
import com.tuc6.core.model.Pt
import com.tuc6.core.snap.Drift
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One turn of the page in the app in front. The app's own list is asked to scroll, which cannot go
 * the wrong way or press anything; only an app without one gets a swipe. Then it is looked at: did
 * the page move, and the right way? If it went the other way, it is swiped back the right way.
 * Call off the main thread.
 */
class PageTurn(private val service: AccessibilityService) {
    enum class Turned {
        MOVED,
        /** It cannot go further that way. */
        END,
        /** The person touched the screen in the middle of it. */
        TOUCHED,
    }

    private val main = Handler(Looper.getMainLooper())
    /** A finger of TUC's own is on the screen now. */
    @Volatile var touching = false; private set
    /** This page goes the other way round when swiped. */
    private var mirrored = false

    /** [stopped] is asked right before anything is touched. */
    fun once(d: Direction, little: Boolean = false, stopped: () -> Boolean = { false }): Turned {
        val before = ScreenEyes.page(service)
        if (stopped()) return Turned.END
        val list = if (little) null else ScreenEyes.scroller(service, d)
        if (list != null) {
            if (list.first.performAction(list.second) && moved(before)) {
                if (Drift.of(before, ScreenEyes.page(service)) != d.opposite()) return Turned.MOVED
            } else if (ScreenEyes.scroller(service, d) == null) return Turned.END
        } else if (ScreenEyes.scroller(service, d.opposite()) != null && ScreenEyes.scroller(service, d) == null) {
            return Turned.END // there is a page, and this is its end: a swipe would only refresh it
        }
        if (stopped()) return Turned.END
        val then = ScreenEyes.page(service)
        if (!swipe(if (mirrored) d.opposite() else d, little)) return Turned.TOUCHED
        if (!moved(then)) return Turned.END
        if (Drift.of(then, ScreenEyes.page(service)) == d.opposite() && !stopped()) {
            mirrored = !mirrored
            repeat(2) { if (!swipe(if (mirrored) d.opposite() else d, little)) return Turned.TOUCHED }
            moved(null)
        }
        return Turned.MOVED
    }

    /** Waits until the page has moved and holds still again; false when it did not move at all. */
    private fun moved(before: List<com.tuc6.core.model.UiElement>?): Boolean {
        var now = emptyList<com.tuc6.core.model.UiElement>()
        Settle.Watcher(grab = { now = ScreenEyes.page(service); Drift.still(now) }, intervalMs = 80, capMs = 900, giveUpMs = 420).waitAfter(before?.let(Drift::still))
        // Nothing with a name on it (a game, a picture): there is no telling, so it is taken to have moved.
        return before.isNullOrEmpty() || Drift.moved(before, now)
    }

    private fun swipe(d: Direction, little: Boolean): Boolean {
        val (from, to) = path(d, little, service.resources.displayMetrics.let { it.widthPixels.toFloat() to it.heightPixels.toFloat() })
        val p = Path().apply { moveTo(from.x, from.y); lineTo(to.x, to.y) }
        // Slowly for a little: a quick one would fly on by itself.
        touching = true
        try { return gesture(service, main, GestureDescription.StrokeDescription(p, 0, if (little) 600 else 320)) } finally { touching = false }
    }

    companion object {
        /** Where the finger goes for the page to show what is [d]: up the screen for DOWN. */
        fun path(d: Direction, little: Boolean, screen: Pair<Float, Float>): Pair<Pt, Pt> {
            val (w, h) = screen
            val far = if (little) 0.18f else 0.42f
            fun up(y: Float) = Pt(w / 2, h * y)
            fun side(x: Float) = Pt(w * x, h / 2)
            return when (d) {
                Direction.DOWN -> up(0.72f) to up(0.72f - far)
                Direction.UP -> up(0.30f) to up(0.30f + far)
                Direction.RIGHT -> side(0.85f) to side(0.85f - far * 1.6f)
                Direction.LEFT -> side(0.15f) to side(0.15f + far * 1.6f)
            }
        }

        /** Touches the screen; false when the phone refused or the person's own finger came in between. */
        fun gesture(service: AccessibilityService, main: Handler, stroke: GestureDescription.StrokeDescription): Boolean {
            val done = CountDownLatch(1)
            var ok = false
            main.post {
                val sent = service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) { ok = true; done.countDown() }
                    override fun onCancelled(g: GestureDescription?) { done.countDown() }
                }, null)
                if (!sent) done.countDown()
            }
            done.await(3, TimeUnit.SECONDS)
            return ok
        }
    }
}

package com.tuc6.app.head

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.TextView
import android.widget.Toast
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Glyphs
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudTextView
import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import com.tuc6.core.snap.HeadSpot
import kotlin.math.hypot

/**
 * The bubble itself and what goes with it: the cross that turns it off, which comes up while it is
 * dragged, and the balloon beside it with a few words. It rests half-faded and a little past the edge
 * of the screen, and moves only when there is something to show, so that it costs no battery.
 */
class HeadOrb(private val host: Head.Host, private val head: Head) {
    private val ctx = host.ctx
    private val d = ctx.resources.displayMetrics.density
    private val size = SIZE * d
    val view = OrbView(ctx)
    private val lp = Head.window(host.type, size.toInt(), size.toInt(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    private var room = Rect(0f, 0f, 0f, 0f)
    /** Where it was left, and where it is while that would cover what an arrow points at. */
    private var home = HeadSpot()
    private var spot = HeadSpot()
    private var targets: List<Rect> = emptyList()
    private var glide: ValueAnimator? = null
    private var balloon: TextView? = null
    private val cross = CrossView(ctx)
    private val quiet = Runnable { hush() }

    fun up(room: Rect, spot: HeadSpot) {
        this.room = room; home = spot; this.spot = spot
        val p = spot.at(room, size, tuck())
        lp.x = p.x.toInt(); lp.y = p.y.toInt()
        host.wm.addView(view, lp)
    }

    fun gone() {
        glide?.cancel()
        hush(); uncross()
        runCatching { host.wm.removeView(view) }
    }

    fun place(room: Rect) { this.room = room; hush(); settle() }

    fun show(state: ChatLog.State, level: Float, unread: Boolean) {
        view.level = level
        if (view.state == state && view.unread == unread) return
        val rested = view.resting
        view.state = state; view.unread = unread
        view.contentDescription = "Jarvis" + (if (unread) ", new answer" else "") + ". Tap to chat, hold to talk."
        if (rested != view.resting) settle()
    }

    fun away(hide: Boolean) {
        view.visibility = if (hide) View.INVISIBLE else View.VISIBLE
        balloon?.visibility = view.visibility
    }

    fun keepClear(targets: List<Rect>) {
        if (targets == this.targets) return
        this.targets = targets
        if (!view.dragging) settle()
    }

    /** A little past the edge while there is nothing to tell. */
    private fun tuck() = if (view.resting) size * 0.2f else 0f

    /** To its place, or to the nearest one where it covers no target. */
    private fun settle() {
        spot = home.clearOf(targets, room, size, 6 * d)
        val p = spot.at(room, size, tuck())
        glideTo(p.x, p.y)
    }

    private fun glideTo(x: Float, y: Float) {
        glide?.cancel()
        val fromX = lp.x; val fromY = lp.y
        if (fromX == x.toInt() && fromY == y.toInt()) return
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220; interpolator = DecelerateInterpolator()
            addUpdateListener { val t = it.animatedValue as Float; moveTo(fromX + (x - fromX) * t, fromY + (y - fromY) * t) }
            start()
        }
    }

    private fun moveTo(x: Float, y: Float) { lp.x = x.toInt(); lp.y = y.toInt(); runCatching { host.wm.updateViewLayout(view, lp) } }

    // ---- a few words beside it ---------------------------------------------------------------------------

    /** What it heard or answered, for a moment. A tap opens the chat. */
    fun say(words: String) {
        val t = words.trim().take(220)
        if (t.isEmpty()) return
        val b = balloon ?: Hud.label(HudTextView(ctx), sizeSp = 13.5f).apply {
            background = Hud.PanelDrawable(ctx, deep = true)
            setPadding((14 * d).toInt(), (9 * d).toInt(), (14 * d).toInt(), (9 * d).toInt())
            maxLines = 5
            maxWidth = (room.w - size * 1.6f).coerceAtMost(280 * d).toInt()
            setOnClickListener { head.expand() }
        }.also { balloon = it }
        b.text = t
        if (!b.isAttachedToWindow) {
            val at = Head.window(host.type, -2, -2, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
                gravity = Gravity.TOP or if (spot.right) Gravity.END else Gravity.START
                x = (size * 1.1f).toInt(); y = lp.y
            }
            if (runCatching { host.wm.addView(b, at) }.isFailure) { balloon = null; return }
        }
        view.removeCallbacks(quiet)
        view.postDelayed(quiet, (2_500L + t.length * 55L).coerceAtMost(12_000L))
    }

    private fun hush() { view.removeCallbacks(quiet); balloon?.let { runCatching { host.wm.removeView(it) } }; balloon = null }

    // ---- turning it off by hand ------------------------------------------------------------------------------

    private val hole get() = Pt(room.x + room.w / 2, room.y + room.h - 84 * d)

    private fun showCross() {
        if (cross.isAttachedToWindow) return
        val w = (CROSS * d).toInt()
        val at = Head.window(host.type, w, w, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply { x = (hole.x - w / 2).toInt(); y = (hole.y - w / 2).toInt() }
        runCatching { host.wm.addView(cross, at) }
    }

    private fun uncross() { cross.lit = false; if (cross.isAttachedToWindow) runCatching { host.wm.removeView(cross) } }

    private fun dragged(cx: Float, cy: Float) {
        val over = HeadSpot.over(cx, cy, hole, 62 * d)
        if (over != cross.lit) { cross.lit = over; if (over) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
        // Near the cross it is drawn onto it.
        if (over) moveTo(hole.x - size / 2, hole.y - size / 2) else moveTo(cx - size / 2, cy - size / 2)
    }

    private fun dropped(cx: Float, cy: Float, vx: Float, vy: Float) {
        val off = cross.lit
        uncross()
        if (off) {
            Toast.makeText(ctx, "Bubble off. Turn it on again in the chat, or say \"bubble on\".", Toast.LENGTH_LONG).show()
            head.turn(false)
            return
        }
        home = HeadSpot.dropped(cx, cy, vx, vy, room, size)
        head.movedTo(home)
        settle()
    }

    /** Dark glass, a thin ring with two bright arcs, and TUC's arrowhead; the arcs turn while Jarvis is at work. */
    @SuppressLint("ViewConstructor")
    inner class OrbView(ctx: Context) : View(ctx) {
        var state = ChatLog.State.IDLE
            set(v) { field = v; wake() }
        var level = 0f
            set(v) { field = v; if (state == ChatLog.State.LISTENING) invalidate() }
        var unread = false
            set(v) { field = v; wake() }
        var dragging = false
            private set
        /** Nothing to show or to tell, and not touched for a while. */
        var resting = true
            private set
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arrow = Path()
        private var glass: Shader? = null
        private val box = RectF()
        private var turn = 0f
        private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 1600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { turn = it.animatedValue as Float; invalidate() }
        }
        private val rest = Runnable { if (state == ChatLog.State.IDLE && !dragging) { resting = true; settle(); animate().alpha(if (unread) 0.9f else 0.6f).setDuration(400) } }

        init {
            alpha = 0.6f
            isClickable = true; isLongClickable = true
            contentDescription = "Jarvis. Tap to chat, hold to talk."
            // Dragged from the edge of the screen it moves, and is no "back".
            addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ -> v.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, r - l, b - t)) }
        }

        private fun wake() {
            removeCallbacks(rest)
            resting = false
            animate().cancel(); alpha = 1f
            val works = state == ChatLog.State.THINKING || state == ChatLog.State.LISTENING
            if (works && !spin.isStarted) spin.start() else if (!works && spin.isStarted) { spin.cancel(); turn = 0f }
            if (state == ChatLog.State.IDLE) postDelayed(rest, 3_000)
            invalidate()
        }

        override fun onDetachedFromWindow() { spin.cancel(); removeCallbacks(rest); removeCallbacks(held); super.onDetachedFromWindow() }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val m = w / 2f; val r = m - 3 * d
            glass = RadialGradient(m, m - r * 0.3f, (r * 1.4f).coerceAtLeast(1f), Color.argb(250, 12, 52, 74), Hud.GLASS_DEEP, Shader.TileMode.CLAMP)
            box.set(m - r + 4 * d, m - r + 4 * d, m + r - 4 * d, m + r - 4 * d)
        }

        override fun onDraw(c: Canvas) {
            val m = width / 2f; val r = m - 3 * d
            val hears = state == ChatLog.State.LISTENING
            fill.shader = glass
            c.drawCircle(m, m, r, fill)
            if (hears && level > 0.05f) {
                fill.shader = RadialGradient(m, m, r, intArrayOf(0, Color.argb((70 + 160 * level).toInt().coerceAtMost(230), 0, 229, 255), 0), floatArrayOf(0.3f, 0.35f + 0.5f * level.coerceIn(0f, 1f), 1f), Shader.TileMode.CLAMP)
                c.drawCircle(m, m, r, fill)
            }
            fill.shader = null
            ring.color = Hud.CYAN; ring.strokeWidth = 1.1f * d; ring.alpha = 130; ring.clearShadowLayer()
            c.drawCircle(m, m, r, ring)
            ring.alpha = 255; ring.strokeWidth = 2.4f * d; ring.setShadowLayer(4 * d, 0f, 0f, Hud.CYAN)
            for (k in 0..1) c.drawArc(box, turn + 180f * k + 200f, 74f, false, ring)
            if (hears) Glyphs.draw(c, Glyph.MIC, m, m, r * 0.95f, Hud.TEXT)
            else {
                val u = r / 50f
                arrow.reset(); arrow.moveTo(m - 16 * u, m - 18 * u); arrow.lineTo(m + 22 * u, m - 2 * u); arrow.lineTo(m + 6 * u, m + 2 * u); arrow.lineTo(m + 2 * u, m + 18 * u); arrow.close()
                fill.color = Hud.CYAN; c.drawPath(arrow, fill)
            }
            // On the side that is never past the edge of the screen.
            if (unread) {
                val x = if (spot.right) m - r * 0.68f else m + r * 0.68f; val y = m - r * 0.68f
                fill.color = Hud.GLASS_DEEP; c.drawCircle(x, y, 6.2f * d, fill)
                fill.color = Hud.AMBER; c.drawCircle(x, y, 4.6f * d, fill)
            }
        }

        // ---- touch: tap, hold, drag ------------------------------------------------------------------

        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var downX = 0f; private var downY = 0f
        private var offX = 0f; private var offY = 0f
        private var heldNow = false
        private var speed: VelocityTracker? = null
        private val held = Runnable { heldNow = true; performLongClick() }

        @SuppressLint("ClickableViewAccessibility") // performClick is called below
        override fun onTouchEvent(e: MotionEvent): Boolean {
            // The window moves with the finger, so only the place on the screen counts.
            val x = e.rawX; val y = e.rawY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    glide?.cancel(); wake(); hush()
                    downX = x; downY = y; offX = lp.x + size / 2 - x; offY = lp.y + size / 2 - y
                    heldNow = false; dragging = false
                    speed = VelocityTracker.obtain()
                    postDelayed(held, HOLD_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && !heldNow && hypot(x - downX, y - downY) > slop) { dragging = true; removeCallbacks(held); showCross() }
                    if (dragging) dragged(x + offX, y + offY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(held)
                    val v = speed; speed = null
                    v?.computeCurrentVelocity(1000)
                    if (dragging) { dragging = false; dropped(x + offX, y + offY, v?.xVelocity ?: 0f, v?.yVelocity ?: 0f) }
                    else if (!heldNow && e.actionMasked == MotionEvent.ACTION_UP) performClick()
                    v?.recycle()
                    wakeLater()
                    return true
                }
            }
            speed?.let { t -> val s = MotionEvent.obtain(e); s.setLocation(x, y); t.addMovement(s); s.recycle() }
            return true
        }

        private fun wakeLater() { if (isAttachedToWindow) wake() }

        override fun performClick(): Boolean { super.performClick(); head.expand(); return true }
        override fun performLongClick(): Boolean { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); head.talk(); return true }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_DISMISS, "Turn the bubble off"))
        }

        override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
            if (action == AccessibilityNodeInfo.ACTION_DISMISS) { head.turn(false); return true }
            return super.performAccessibilityAction(action, arguments)
        }
    }

    /** Where the bubble is dropped to turn it off. */
    @SuppressLint("ViewConstructor")
    class CrossView(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        var lit = false
            set(v) { field = v; invalidate() }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
        private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.MONO; textSize = 10 * d; textAlign = Paint.Align.CENTER; color = Hud.TEXT }

        override fun onDraw(c: Canvas) {
            val m = width / 2f; val r = (if (lit) 38 else 30) * d
            fill.color = if (lit) Color.argb(235, 90, 16, 26) else Color.argb(225, 8, 20, 34)
            c.drawCircle(m, m, r, fill)
            ring.color = Hud.RED; ring.setShadowLayer((if (lit) 10 else 4) * d, 0f, 0f, Hud.RED)
            c.drawCircle(m, m, r, ring)
            if (!lit) Glyphs.draw(c, Glyph.CROSS, m, m, 24 * d, Hud.RED)
            words.setShadowLayer(3 * d, 0f, 0f, Color.BLACK)
            c.drawText("TURN OFF", m, m + 54 * d, words)
        }
    }

    companion object {
        private const val SIZE = 48
        private const val CROSS = 120
        private const val HOLD_MS = 420L
    }
}

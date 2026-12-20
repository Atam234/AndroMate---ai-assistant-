package com.tuc6.app.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * The small floating TUC orb. 44 dp, it rests against the screen edge half-faded so it stays out
 * of the way, wakes up when touched, spins while TUC is thinking, pulses while listening, and
 * shows a dot when an answer is waiting in the chat. Tap: open chat. Long-press: ask by voice.
 */
class Bubble(private val context: Context, private val wm: WindowManager, private val onTap: () -> Unit, private val onLongPress: () -> Unit) {
    enum class State { IDLE, THINKING, LISTENING, LIVE, ACTING }

    private val size = Hud.dp(context, 44f).toInt()
    private val view = OrbView(context)
    private val lp = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = context.resources.displayMetrics.widthPixels - size + size / 4
        y = (context.resources.displayMetrics.heightPixels * 0.42f).toInt()
    }

    var state = State.IDLE
        set(v) { field = v; view.awake(); view.invalidate() }
    var unread = false
        set(v) { field = v; view.invalidate() }

    /** The orb's view, for previews and tests. */
    val preview: View get() = view

    fun attach() { wm.addView(view, lp); view.contentDescription = "TUC: tap to chat, long-press to talk" }
    fun detach() { runCatching { wm.removeView(view) } }
    /** Full brightness for a moment (the wake word was heard). */
    fun awake() = view.awake()
    fun hide() { view.visibility = View.INVISIBLE }
    fun show() { view.visibility = View.VISIBLE }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class OrbView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.MONO; textSize = 10.5f * d; color = Hud.TEXT; textAlign = Paint.Align.CENTER; letterSpacing = 0.1f }
        private var t = 0f
        private var lastTouch = System.currentTimeMillis()
        private val spinner = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener {
                t += 0.016f
                val idle = state == State.IDLE && System.currentTimeMillis() - lastTouch > 2500
                alpha += ((if (idle) 0.55f else 1f) - alpha) * 0.08f
                invalidate()
            }
        }
        private var downX = 0f; private var downY = 0f; private var startX = 0; private var startY = 0
        private var moved = false; private var longFired = false
        private val longPress = Runnable { if (!moved) { longFired = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); onLongPress() } }

        init {
            setOnTouchListener { _, e -> touch(e); true }
        }

        fun awake() { lastTouch = System.currentTimeMillis() }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); spinner.start() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); spinner.cancel() }

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f; val r = c - 4f * d
            val accent = if (state == State.LIVE || state == State.ACTING) Hud.AMBER else Hud.CYAN
            fill.shader = RadialGradient(c, c, r, intArrayOf(Color.argb(240, 10, 40, 60), Hud.GLASS_DEEP), null, Shader.TileMode.CLAMP)
            canvas.drawCircle(c, c, r, fill)
            fill.shader = null
            ring.color = accent; ring.setShadowLayer(5f * d, 0f, 0f, accent)
            ring.strokeWidth = 1.2f * d; ring.alpha = 140
            canvas.drawCircle(c, c, r, ring)
            val box = RectF(c - r + 3f * d, c - r + 3f * d, c + r - 3f * d, c + r - 3f * d)
            val speed = when (state) { State.THINKING -> 520f; State.ACTING -> 700f; State.LISTENING, State.LIVE -> 200f; State.IDLE -> 50f }
            ring.strokeWidth = 2.4f * d; ring.alpha = 255
            canvas.drawArc(box, t * speed, 80f, false, ring)
            canvas.drawArc(box, t * speed + 180f, 80f, false, ring)
            if (state == State.LISTENING || state == State.LIVE) {
                ring.strokeWidth = 1.5f * d; ring.alpha = (120 + 120 * sin(t * 8f)).toInt().coerceIn(0, 255)
                canvas.drawCircle(c, c, r - 8f * d + 2f * d * sin(t * 8f), ring)
            }
            canvas.drawText("TUC", c, c + text.textSize * 0.36f, text)
            // Top centre: still visible while the orb is tucked against either edge.
            if (unread) { fill.color = Hud.AMBER; canvas.drawCircle(c, 5f * d, 4f * d, fill) }
        }

        private fun touch(e: MotionEvent) {
            awake()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; longFired = false
                    postDelayed(longPress, 550)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) + abs(e.rawY - downY) > 10 * d) { moved = true; removeCallbacks(longPress) }
                    if (moved) { lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt(); wm.updateViewLayout(this, lp) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPress)
                    if (moved) snapToEdge() else if (!longFired && e.actionMasked == MotionEvent.ACTION_UP) onTap()
                }
            }
        }

        /** Rest against the nearer side, a quarter tucked off-screen. */
        private fun snapToEdge() {
            val w = resources.displayMetrics.widthPixels
            val target = if (lp.x + size / 2 < w / 2) -size / 4 else w - size + size / 4
            lp.y = lp.y.coerceIn(0, resources.displayMetrics.heightPixels - size)
            ValueAnimator.ofInt(lp.x, target).apply {
                duration = 220; interpolator = DecelerateInterpolator()
                addUpdateListener { lp.x = it.animatedValue as Int; runCatching { wm.updateViewLayout(this@OrbView, lp) } }
            }.start()
        }
    }
}

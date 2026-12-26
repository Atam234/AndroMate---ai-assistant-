package com.tuc6.app.overlay

import com.tuc6.app.tuc
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * The strip at the top of the screen while the agent works: which step, what it is doing, and a
 * STOP button that always works. When a step needs a yes, the strip turns amber and asks.
 * It hides itself while the agent looks at or touches the screen, so it never gets in the way.
 */
@SuppressLint("SetTextI18n")
class AgentBar(
    private val ctx: Context, private val wm: WindowManager,
    /** Back, pause or go on, and next, while a text is read aloud. */
    private val onRead: (com.tuc6.core.read.ReadIntent.Command) -> Unit = {},
    /** The person touched the screen outside this strip. */
    private val onTouchElsewhere: () -> Unit = {},
    private val onStop: () -> Unit,
) {
    private val d = ctx.resources.displayMetrics.density
    private val root = FrameLayout(ctx)
    private val panel = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
    private val head = Hud.label(HudTextView(ctx), mono = true, sizeSp = 11f, color = Hud.CYAN)
    private val body = Hud.label(HudTextView(ctx), sizeSp = 14.5f).apply { maxLines = 3 }
    private val stop = button("Stop", Glyph.STOP, Hud.RED) { onStop() }
    private val answers = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; visibility = View.GONE }
    private val controls = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; visibility = View.GONE }
    private val pause = HudKit.dial(ctx, Glyph.PAUSE, "Pause") {
        onRead(if (paused) com.tuc6.core.read.ReadIntent.Command.GO_ON else com.tuc6.core.read.ReadIntent.Command.PAUSE)
    }
    private val back = HudKit.dial(ctx, Glyph.BACK, "Back") { onRead(com.tuc6.core.read.ReadIntent.Command.BACK) }
    private var paused = false
    private var guide = false
    private var low = false
    private var answer: ((Boolean) -> Unit)? = null
    var isShown = false
        private set

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP; y = dp(34) }

    init {
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(head, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(stop)
        panel.addView(top)
        panel.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        answers.addView(button("No", Glyph.CROSS, Hud.TEXT_DIM) { reply(false) })
        answers.addView(button("Yes, do it", Glyph.CHECK, Hud.AMBER) { reply(true) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        panel.addView(answers, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        fun control(v: View) = controls.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12); marginEnd = dp(12) })
        control(back)
        control(pause)
        control(HudKit.dial(ctx, Glyph.NEXT, "Next") { onRead(com.tuc6.core.read.ReadIntent.Command.NEXT) })
        panel.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        root.addView(panel, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), 0, dp(10), 0) })
        root.setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_OUTSIDE) onTouchElsewhere(); false }
        style(Hud.CYAN)
    }

    /** The bar's view, for previews and tests. */
    val view: View get() = root

    /** [low]: at the bottom, out of the way of the text being read. */
    fun show(low: Boolean = false, stayOn: Boolean = low, dials: Boolean = low) {
        guide = false
        place(low, stayOn, dials)
    }

    private fun place(low: Boolean, stayOn: Boolean, dials: Boolean) {
        controls.visibility = if (dials) View.VISIBLE else View.GONE
        this.low = low
        val at = if (low) Gravity.BOTTOM else Gravity.TOP
        if (isShown && lp.gravity == at && (lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) == stayOn) return
        if (isShown) runCatching { wm.removeView(root) }
        lp.gravity = at; lp.y = dp(if (low) 64 else 34)
        body.maxLines = if (low) 8 else 3
        // A long text takes longer than the screen's own time-out.
        val awake = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        lp.flags = if (stayOn) lp.flags or awake else lp.flags and awake.inv()
        wm.addView(root, lp); isShown = true
    }

    /** One line of a text being read aloud. */
    fun reading(headline: String, text: String, paused: Boolean) {
        this.paused = paused
        pause.glyph = if (paused) Glyph.PLAY else Glyph.PAUSE
        back.glyph = Glyph.BACK; back.contentDescription = "Back"
        show(low = true)
        step(headline, text)
    }

    /** One step of being led through something: what to do, and Again, Pause and Next. */
    fun guiding(headline: String, text: String, paused: Boolean, low: Boolean) {
        this.paused = paused
        pause.glyph = if (paused) Glyph.PLAY else Glyph.PAUSE
        back.glyph = Glyph.SOUND; back.contentDescription = "Say it again"
        place(low, stayOn = true, dials = true)
        guide = true
        body.maxLines = 6
        step(headline, text)
    }

    /** The keyboard is up: the strip must not lie on it, and is small so that the field can be seen. */
    fun dodge(keyboard: Boolean) {
        if (!guide || !isShown) return
        val dials = if (keyboard) View.GONE else View.VISIBLE
        if (controls.visibility == dials && !(keyboard && low)) return
        place(low && !keyboard, stayOn = true, dials = !keyboard)
        body.maxLines = if (keyboard) 3 else 6
    }

    /** A live talk: who is talking and the last words; the screen stays on. */
    fun live(headline: String, text: String) { show(stayOn = true); step(headline, text) }

    /** A question waits for its yes or no. */
    val asking: Boolean get() = answer != null

    fun dismiss() { if (isShown) { runCatching { wm.removeView(root) }; isShown = false }; reply(false) }

    /** Out of the way while the agent takes a screenshot or touches the screen. */
    fun hideForAWhile(hidden: Boolean) { root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE }

    fun step(headline: String, text: String) {
        style(Hud.CYAN)
        head.text = headline
        body.text = root.context.tuc.phrase(text)
        answers.visibility = View.GONE
    }

    /** Asks the user; [onAnswer] gets exactly one answer (no, if the bar is dismissed first). */
    fun ask(headline: String, text: String, onAnswer: (Boolean) -> Unit) {
        answer?.invoke(false)
        answer = onAnswer
        style(Hud.AMBER)
        head.text = headline
        body.text = root.context.tuc.phrase(text)
        answers.visibility = View.VISIBLE
        root.visibility = View.VISIBLE
    }

    /** The answer was said, not tapped. */
    fun answer(yes: Boolean) = reply(yes)

    private fun reply(yes: Boolean) {
        val a = answer ?: return
        answer = null
        answers.visibility = View.GONE
        style(Hud.CYAN)
        a(yes)
    }

    private fun style(accent: Int) {
        panel.background = Hud.PanelDrawable(ctx, accent = accent, deep = true)
        head.setTextColor(accent)
    }

    private fun button(text: String, glyph: Glyph, color: Int, onClick: () -> Unit) = HudKit.chip(ctx, text, glyph, color, onClick)

    private fun dp(v: Int) = (v * d).toInt()
}

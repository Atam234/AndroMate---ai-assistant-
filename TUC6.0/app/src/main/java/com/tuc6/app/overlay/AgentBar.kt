package com.tuc6.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The strip at the top of the screen while the agent works: which step, what it is doing, and a
 * STOP button that always works. When a step needs a yes, the strip turns amber and asks.
 * It hides itself while the agent looks at or touches the screen, so it never gets in the way.
 */
@SuppressLint("SetTextI18n")
class AgentBar(private val ctx: Context, private val wm: WindowManager, private val onStop: () -> Unit) {
    private val d = ctx.resources.displayMetrics.density
    private val root = FrameLayout(ctx)
    private val panel = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
    private val head = Hud.label(TextView(ctx), mono = true, sizeSp = 11f, color = Hud.CYAN)
    private val body = Hud.label(TextView(ctx), sizeSp = 14.5f).apply { maxLines = 3 }
    private val stop = button("■ STOP", Hud.RED) { onStop() }
    private val answers = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; visibility = View.GONE }
    private var answer: ((Boolean) -> Unit)? = null
    var isShown = false
        private set

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP; y = dp(34) }

    init {
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(head, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(stop)
        panel.addView(top)
        panel.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        answers.addView(button("HINDI", Hud.TEXT_DIM) { reply(false) })
        answers.addView(button("OO, GAWIN", Hud.AMBER) { reply(true) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        panel.addView(answers, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(panel, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), 0, dp(10), 0) })
        style(Hud.CYAN)
    }

    /** The bar's view, for previews and tests. */
    val view: View get() = root

    fun show() { if (!isShown) { wm.addView(root, lp); isShown = true } }
    fun dismiss() { if (isShown) { runCatching { wm.removeView(root) }; isShown = false }; reply(false) }

    /** Out of the way while the agent takes a screenshot or touches the screen. */
    fun hideForAWhile(hidden: Boolean) { root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE }

    fun step(headline: String, text: String) {
        style(Hud.CYAN)
        head.text = headline
        body.text = text
        answers.visibility = View.GONE
    }

    /** Asks the user; [onAnswer] gets exactly one answer (no, if the bar is dismissed first). */
    fun ask(headline: String, text: String, onAnswer: (Boolean) -> Unit) {
        answer?.invoke(false)
        answer = onAnswer
        style(Hud.AMBER)
        head.text = headline
        body.text = text
        answers.visibility = View.VISIBLE
        root.visibility = View.VISIBLE
    }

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

    private fun button(text: String, color: Int, onClick: () -> Unit) = Hud.label(TextView(ctx), mono = true, sizeSp = 12f, color = color).apply {
        this.text = text
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply { setColor(Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))); setStroke(dp(1), color); cornerRadius = 16 * d }
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * d).toInt()
}

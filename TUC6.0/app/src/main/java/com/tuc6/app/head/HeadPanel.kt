package com.tuc6.app.head

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.chat.ChatPage
import com.tuc6.app.chat.Composer
import com.tuc6.app.chat.PictureCards
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.tuc
import com.tuc6.core.model.Rect

/**
 * The chat over another app: the same conversation as on the chat screen, from the top of the screen
 * down to where a keyboard begins. Back, Home, the small line at its top or a tap on the app beside it
 * folds it into the bubble again.
 */
@SuppressLint("ViewConstructor")
class HeadPanel(private val host: Head.Host, private val head: Head) {
    private val ctx = host.ctx
    private val d = ctx.resources.displayMetrics.density
    private val log get() = ctx.tuc.chat
    private val state = Hud.label(HudTextView(ctx), mono = true, sizeSp = 10.5f, color = Hud.CYAN).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val page = ChatPage(ctx, small = true, welcome = ::welcome)
    private val composer = Composer(ctx) { head.talk() }
    private val stop = chip("Stop", Glyph.STOP, Hud.AMBER) { ctx.tuc.jarvis.stop() }
    private val column = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Hud.PanelDrawable(ctx, opaque = true)
        setPadding(dp(4), dp(6), dp(4), dp(4))
        addView(header())
        addView(page.view, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(tools())
        addView(composer)
    }
    private val root: FrameLayout = object : FrameLayout(ctx) {
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
            if (e.action == KeyEvent.ACTION_UP) head.collapse()
            return true
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            // Keys of the keyboard are "outside" too, and so is a picture shown whole.
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && !typing() && !PictureCards.showing) head.collapse()
            return true
        }
    }.apply { addView(column, FrameLayout.LayoutParams(-1, -1)); contentDescription = "Jarvis chat" }

    /** For previews and tests. */
    val view: View get() = root
    private lateinit var lp: WindowManager.LayoutParams
    /** Its height without a keyboard, and what a tall keyboard takes of it. */
    private var tall = 0
    private var cut = 0

    fun open(room: Rect, right: Boolean) {
        lp = Head.window(host.type, 0, 0, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        this.right = right
        measure(room)
        root.setOnApplyWindowInsetsListener { _, i -> keyboard(i); i }
        host.wm.addView(root, lp)
        page.render()
        onState()
        column.pivotX = if (right) lp.width.toFloat() else 0f; column.pivotY = lp.height * 0.4f
        column.scaleX = 0.86f; column.scaleY = 0.86f; column.alpha = 0f
        column.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).interpolator = DecelerateInterpolator()
    }
    private var right = true

    fun close() { PictureCards.dismiss(); runCatching { host.wm.removeView(root) } }

    fun place(room: Rect) { cut = 0; measure(room); runCatching { host.wm.updateViewLayout(root, lp) } }

    /** From the top, so that a keyboard, which comes from below, has its room and the app is still seen. */
    private fun measure(room: Rect) {
        val gap = 6 * d
        val w = (room.w - 2 * gap).coerceAtMost(460 * d)
        tall = (room.h * if (room.w > room.h) 0.94f else 0.58f).toInt()
        lp.width = w.toInt(); lp.height = tall - cut
        lp.x = (if (right) room.x + room.w - w - gap else room.x + gap).toInt(); lp.y = (room.y + gap / 2).toInt()
    }

    /** A keyboard that is taller than most still leaves the text box free. */
    private fun keyboard(i: WindowInsets) {
        val over = i.getInsets(WindowInsets.Type.ime()).bottom
        val now = if (over > 0) (cut + over).coerceAtMost(tall / 2) else if (i.isVisible(WindowInsets.Type.ime())) cut else 0
        if (now == cut) return
        cut = now; lp.height = tall - cut
        root.post { runCatching { host.wm.updateViewLayout(root, lp) } }
    }

    private fun typing(): Boolean = TucAccessibilityService.instance?.keyboardUp() ?: (root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true)

    fun onChat(m: ChatLog.Msg?) { page.onChat(m); onState() }

    fun onState() {
        state.text = Composer.stateLine(log)
        state.setTextColor(if (log.state == ChatLog.State.IDLE) Hud.CYAN else Hud.AMBER)
        composer.refresh()
        val works = log.state == ChatLog.State.THINKING || log.state == ChatLog.State.ACTING || ctx.tuc.jarvis.working || ctx.tuc.jarvis.talking
        stop.visibility = if (works) View.VISIBLE else View.GONE
    }

    // ---- what is in it -----------------------------------------------------------------------------------

    private fun header() = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(4), dp(6), dp(2))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 16f, color = Hud.CYAN).apply { text = "JARVIS" })
            addView(state)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(HudKit.dial(ctx, Glyph.WIDEN, "Open the whole chat", hex = true) { head.toScreen() })
        addView(HudKit.dial(ctx, Glyph.SHRINK, "Back to the bubble", hex = true) { head.collapse() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
    }

    private fun tools() = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), 0, dp(10), 0)
            addView(stop)
            addView(chip("What is this?", Glyph.TARGET) { ask("What is on this screen?") })
            addView(chip("Point at", Glyph.POINT) { composer.prefill("show me the ") })
            addView(chip("What do I do here?", Glyph.TEACH) { ask("What do I do here?") })
            addView(chip("Read it", Glyph.READ) { ask("read the whole screen") })
            addView(chip("Live", Glyph.LIVE) { live() })
            addView(chip("New chat", Glyph.PLUS) { log.fresh() })
        })
    }

    private fun ask(t: String) = ctx.tuc.jarvis.send(t)

    private fun live() {
        val svc = TucAccessibilityService.instance
        val why = if (svc == null) "Live needs TUC on in Accessibility." else svc.toggleLive()
        if (why.isNotBlank()) Toast.makeText(ctx, why, Toast.LENGTH_LONG).show()
    }

    private fun welcome(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(14), dp(6), dp(6))
        val brain = ctx.tuc.settings.brainReady
        addView(Hud.label(HudTextView(ctx), sizeSp = 20f).apply { text = "How can I help?" })
        addView(Hud.label(HudTextView(ctx), sizeSp = 13.5f, color = Hud.TEXT_DIM).apply {
            text = if (brain) "Ask me anything, also about the app behind this. I step aside when I point at something or do it for you." else "Give me a brain first: sign in with Google in the chat."
            setPadding(0, dp(4), 0, dp(6))
        })
        if (!brain) addView(chip("Sign in", Glyph.PERSON) { head.toScreen() })
    }

    private fun chip(t: String, g: Glyph, accent: Int = Hud.CYAN, onClick: () -> Unit) = HudKit.chip(ctx, t, g, accent, onClick).apply {
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8); topMargin = dp(4) }
    }

    private fun dp(v: Int) = (v * d).toInt()
}

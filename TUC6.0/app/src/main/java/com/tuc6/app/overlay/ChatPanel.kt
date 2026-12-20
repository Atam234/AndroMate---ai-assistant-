package com.tuc6.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The floating chat: type a question instead of speaking. It sits over the bottom of the screen;
 * sending tucks it away so TUC can look at the app underneath and point, and the answer waits
 * here (tap an answer to point again). A tap outside the panel tucks it away as well.
 */
class ChatPanel(private val ctx: Context, private val wm: WindowManager, private val actions: Actions) {
    interface Actions {
        fun onSend(text: String, teach: Boolean)
        fun onMic()
        fun onLive()
        fun onReplay(index: Int)
        fun onMinimize()
    }

    enum class Who { USER, TUC, SYSTEM }

    private val d = ctx.resources.displayMetrics.density
    private val root = FrameLayout(ctx)
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(8)) }
    private val scroll = ScrollView(ctx).apply { addView(list); isVerticalScrollBarEnabled = false }
    private val input = EditText(ctx)
    private lateinit var teachChip: TextView
    private lateinit var liveChip: TextView
    private lateinit var statusLine: TextView
    private var teach = false
    var isOpen = false
        private set

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, (ctx.resources.displayMetrics.heightPixels * 0.52f).toInt(),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    init { build() }

    /** The panel's view, for previews and tests. */
    val view: View get() = root

    fun open() {
        if (isOpen) return
        wm.addView(root, lp); isOpen = true
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    fun close() {
        if (!isOpen) return
        hideKeyboard()
        runCatching { wm.removeView(root) }; isOpen = false
    }

    /** Adds a message; returns its view so a "thinking…" line can be filled in later. */
    fun add(who: Who, text: String, replayIndex: Int? = null): TextView {
        val tv = TextView(ctx)
        when (who) {
            Who.USER -> {
                Hud.label(tv, sizeSp = 15f)
                tv.background = GradientDrawable().apply { setColor(Color.argb(60, 0, 229, 255)); setStroke(dp(1), Hud.CYAN_SOFT); cornerRadius = 14 * d }
            }
            Who.TUC -> {
                Hud.label(tv, sizeSp = 15f)
                tv.background = Hud.PanelDrawable(ctx, deep = true)
            }
            Who.SYSTEM -> Hud.label(tv, mono = true, sizeSp = 11f, color = Hud.TEXT_DIM)
        }
        tv.text = text
        tv.setPadding(dp(14), dp(10), dp(14), dp(10))
        replayIndex?.let { i -> tv.setOnClickListener { actions.onReplay(i) } }
        val row = LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(6)
            gravity = if (who == Who.USER) Gravity.END else Gravity.START
            if (who == Who.USER) marginStart = dp(48) else marginEnd = dp(28)
        }
        list.addView(tv, row)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return tv
    }

    fun setReplay(tv: TextView, index: Int) { tv.setOnClickListener { actions.onReplay(index) } }

    fun setStatus(s: String) { statusLine.text = s }
    fun setLive(on: Boolean) { chipStyle(liveChip, on, Hud.AMBER) }
    fun setInput(s: String) { input.setText(s); input.setSelection(s.length) }

    // ---- layout ---------------------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun build() {
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Hud.PanelDrawable(ctx, deep = true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        // Header: status readout and the tuck-away button.
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusLine = Hud.label(TextView(ctx), mono = true, sizeSp = 11f, color = Hud.CYAN).apply { text = "TUC ▸ ONLINE" }
        header.addView(statusLine, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(iconButton("—", "Tuck away") { actions.onMinimize() })
        panel.addView(header)

        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Quick chips: one tap fills or does the common things.
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(chip("Saan ang…") { setInput("Saan ang ") ; input.requestFocus(); showKeyboard() })
        chips.addView(chip("Jarvis, …") { setInput("Jarvis, "); input.requestFocus(); showKeyboard() })
        chips.addView(chip("Ano ito?") { actions.onSend("Ano ang nasa screen ko at ano ang puwede kong gawin dito?", false) })
        teachChip = chip("Turuan ako") { teach = !teach; chipStyle(teachChip, teach, Hud.CYAN); input.hint = if (teach) "Ano ang gusto mong matutunan?" else "Itanong o iutos: Saan ang… / Buksan ang…" }
        chips.addView(teachChip)
        liveChip = chip("Live") { actions.onLive() }
        chips.addView(liveChip)
        panel.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // Input row.
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        Hud.label(input, sizeSp = 15f).apply {
            hint = "Itanong o iutos: Saan ang… / Buksan ang…"; setHintTextColor(Hud.TEXT_DIM)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = GradientDrawable().apply { setColor(Color.argb(120, 0, 20, 32)); setStroke(dp(1), Hud.CYAN_SOFT); cornerRadius = 22 * d }
            setPadding(dp(16), dp(10), dp(16), dp(10)); maxLines = 3
            setOnEditorActionListener { _, id, ev -> if (id == EditorInfo.IME_ACTION_SEND || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { send(); true } else false }
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(iconButton("", "Speak instead") { actions.onMic() }.apply {
            val mic = androidx.core.content.ContextCompat.getDrawable(ctx, com.tuc6.app.R.drawable.ic_mic)!!.mutate()
            mic.setTint(Hud.CYAN); mic.setBounds(0, 0, dp(24), dp(24))
            setCompoundDrawables(mic, null, null, null)
        })
        row.addView(iconButton("➤", "Send") { send() })
        panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        root.addView(panel, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(8), 0, dp(8), dp(8)) })
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { actions.onMinimize(); true } else false }
        add(Who.TUC, "Kumusta! Ako si TUC. Itanong ang hinahanap mo, hal. \"Saan ang Wi-Fi?\", at ituturo ko. O utusan mo ako, hal. \"Buksan ang YouTube at hanapin ang lofi\", at gagawin ko.")
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        val wasTeach = teach
        if (teach) { teach = false; chipStyle(teachChip, false, Hud.CYAN) }
        actions.onSend(text, wasTeach)
    }

    private fun chip(text: String, onClick: () -> Unit) = Hud.label(TextView(ctx), mono = true, sizeSp = 11.5f, color = Hud.CYAN).apply {
        this.text = text
        setPadding(dp(12), dp(7), dp(12), dp(7))
        chipStyle(this, false, Hud.CYAN)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
    }

    private fun chipStyle(tv: TextView, on: Boolean, accent: Int) {
        tv.background = GradientDrawable().apply {
            setColor(if (on) Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent)) else Color.argb(40, 0, 229, 255))
            setStroke(dp(1), accent); cornerRadius = 16 * d
        }
        tv.setTextColor(if (on) Color.WHITE else accent)
    }

    private fun iconButton(glyph: String, desc: String, onClick: () -> Unit) = Hud.label(TextView(ctx), sizeSp = 18f, color = Hud.CYAN).apply {
        text = glyph; contentDescription = desc; gravity = Gravity.CENTER
        setPadding(dp(12), dp(6), dp(12), dp(6))
        setOnClickListener { onClick() }
    }

    private fun showKeyboard() { ctx.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0) }
    private fun hideKeyboard() { ctx.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0) }
    private fun dp(v: Int) = (v * d).toInt()
}

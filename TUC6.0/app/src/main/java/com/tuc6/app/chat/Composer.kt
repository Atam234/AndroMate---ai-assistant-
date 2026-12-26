package com.tuc6.app.chat

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.tuc

/** The box to type in with the microphone and Send beside it, on the chat screen and in the chat head's panel. */
@SuppressLint("ViewConstructor")
class Composer(ctx: Context, onMic: () -> Unit) : LinearLayout(ctx) {
    private val log get() = context.tuc.chat
    val input = EditText(ctx).apply {
        Hud.label(this, sizeSp = 16f)
        hint = HINT
        setHintTextColor(Hud.TEXT_DIM)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        maxLines = 5
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnEditorActionListener { _, id, e -> if (id == EditorInfo.IME_ACTION_SEND || e?.keyCode == KeyEvent.KEYCODE_ENTER) { send(); true } else false }
        background = HudKit.field(ctx)
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    private val mic = HudKit.dial(ctx, Glyph.MIC, "Speak") { onMic() }
    private val go = HudKit.dial(ctx, Glyph.SEND, "Send") { send() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(dp(10), dp(6), dp(10), dp(10))
        addView(input, LayoutParams(0, -2, 1f))
        addView(mic, LayoutParams(-2, -2).apply { marginStart = dp(6) })
        addView(go, LayoutParams(-2, -2).apply { marginStart = dp(4) })
    }

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        context.tuc.jarvis.send(t)
    }

    /** Words to go on from. */
    fun prefill(s: String) { input.setText(s); input.setSelection(s.length); input.requestFocus() }

    /** Shows what Jarvis is doing now. */
    fun refresh() {
        val hears = log.state == ChatLog.State.LISTENING
        mic.active = hears
        mic.level = log.level
        // What it hears shows where the words will go.
        input.hint = if (!hears) HINT else log.heard.ifBlank { "Listening…" }
        go.active = log.state == ChatLog.State.THINKING || log.state == ChatLog.State.ACTING
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val HINT = "Message Jarvis…"

        /** What Jarvis is doing now, on one line. */
        fun stateLine(log: ChatLog): String = when (log.state) {
            ChatLog.State.IDLE -> "● READY" + if (log.status.isNotBlank()) " · ${log.status.take(60)}" else ""
            ChatLog.State.LISTENING -> (if (log.whisper) "🎙 WHISPER ▸ " else "🎙 ") + (if (log.heard.isNotBlank()) log.heard.takeLast(60) else if (log.whisper) "I hear you…" else "LISTENING… speak after the chime")
            ChatLog.State.THINKING -> "⟳ THINKING…"
            ChatLog.State.ACTING -> "⚙ WORKING… (STOP to end it)"
            ChatLog.State.LIVE -> "≋ LIVE"
        }
    }
}

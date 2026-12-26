package com.tuc6.app.memory

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudButton
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.tuc
import com.tuc6.core.memory.Fact
import com.tuc6.core.memory.Memory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything Jarvis remembers about you, to be read, added to and taken away. */
class MemoryActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var state: TextView
    private lateinit var input: EditText
    private lateinit var wipe: HudButton
    private val store get() = tuc.memories

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Hud.GLASS_DEEP
        window.navigationBarColor = Hud.GLASS_DEEP
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(28), dp(16), dp(48)) }
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(HudKit.dial(this@MemoryActivity, Glyph.BACK, "Back", hex = true) { finish() }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) })
            addView(Hud.label(HudTextView(context), mono = true, sizeSp = 28f, color = Hud.CYAN).apply { text = "MEMORY" })
        })
        col.addView(note("What Jarvis remembers about you. Tell him: \"tandaan mo na si Ana ang kapatid ko\", \"remember that I am allergic to shrimp\", \"lagi mong paikliin ang sagot mo\". He also keeps lasting things you mention, and shows it under his answer each time."))
        col.addView(HudKit.check(CheckBox(this)).apply {
            text = "Remember what I tell him"; isChecked = store.on; setTextColor(Hud.TEXT)
            setOnCheckedChangeListener { _, v -> store.on = v; show() }
        })
        input = EditText(this).apply {
            Hud.label(this, sizeSp = 15f)
            hint = "Something he should know"; setHintTextColor(Hud.TEXT_DIM); background = HudKit.field(this@MemoryActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12)); maxLines = 4; imeOptions = EditorInfo.IME_ACTION_DONE
            setRawInputType(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            setOnEditorActionListener { _, _, _ -> add(); true }
        }
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(HudKit.dial(this@MemoryActivity, Glyph.PLUS, "Add") { add() }, LinearLayout.LayoutParams(dp(50), dp(50)))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        state = note("").also { col.addView(it) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { col.addView(it) }
        wipe = HudKit.button(this, "Forget everything", Glyph.CROSS, Hud.AMBER, solid = false) {
            if (wipe.tag == null) { wipe.tag = true; wipe.glyph = Glyph.WARN; wipe.text = "Tap again: forget all ${store.all.facts.size}" } else { store.clear(); show() }
        }
        col.addView(wipe, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        col.addView(note("It is kept on this phone only, where no other app can read it. While it is on, it goes to Gemini along with your questions, so that he can use it. Passwords, codes and card numbers are never kept."))
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(col) })
    }

    override fun onResume() { super.onResume(); show() }

    private fun add() {
        val t = input.text.toString()
        if (t.isBlank()) return
        val r = store.keep(t)
        if (r is Memory.Kept.Added || r is Memory.Kept.Known) input.text.clear()
        show(when (r) {
            is Memory.Kept.Added -> r.instead?.let { "It takes the place of: ${it.text}" }
            is Memory.Kept.Known -> "He knows that already."
            Memory.Kept.Secret -> "Not kept: he never keeps passwords, codes or card numbers."
            Memory.Kept.Full -> "His memory is full: forget something first."
            Memory.Kept.Nothing -> "Write a little more."
        })
    }

    private fun show(said: String? = null) {
        val facts = store.all.facts.reversed()
        state.text = said ?: if (!store.on) "Off: he uses none of this and keeps nothing new." else if (facts.isEmpty()) "Nothing yet." else if (facts.size == 1) "1 thing" else "${facts.size} things, newest first"
        state.setTextColor(if (said != null || !store.on) Hud.AMBER else Hud.TEXT_DIM)
        list.removeAllViews()
        list.alpha = if (store.on) 1f else 0.5f
        for (f in facts) list.addView(row(f))
        wipe.tag = null; wipe.glyph = Glyph.CROSS; wipe.text = "Forget everything"
        wipe.visibility = if (facts.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun row(f: Fact) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Hud.PanelDrawable(this@MemoryActivity)
        setPadding(dp(16), dp(10), dp(8), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(Hud.label(HudTextView(context), sizeSp = 15.5f).apply { text = f.text; setTextIsSelectable(true) })
            if (f.at > 0) addView(Hud.label(HudTextView(context), mono = true, sizeSp = 10f, color = Hud.TEXT_DIM).apply { text = SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(f.at)).uppercase(); setPadding(0, dp(3), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        addView(HudKit.dial(context, Glyph.CROSS, "Forget: ${f.text}", Hud.AMBER) { store.forget(listOf(f)); show() }, LinearLayout.LayoutParams(dp(44), dp(44)))
    }

    private fun note(t: String) = Hud.label(HudTextView(this), sizeSp = 14f, color = Hud.TEXT_DIM).apply { text = t; setPadding(0, dp(8), 0, dp(6)) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object { fun intent(ctx: Context): Intent = Intent(ctx, MemoryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}

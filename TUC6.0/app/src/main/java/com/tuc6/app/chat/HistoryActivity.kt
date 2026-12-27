package com.tuc6.app.chat

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.tuc6.app.overlay.ContextGauge
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudButton
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.tuc
import com.tuc6.core.talk.Across
import com.tuc6.core.talk.Handoff
import com.tuc6.core.talk.When
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * All conversations with Jarvis: looked through, opened again, handed over to a new one, shared or
 * deleted. On top the one that is open, with how full its window is and the notes he keeps of it.
 */
class HistoryActivity : AppCompatActivity(), ChatLog.Listener {
    private val log get() = tuc.chat
    private lateinit var now: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var state: TextView
    private lateinit var search: EditText
    private lateinit var wipe: HudButton
    private var looking: Job? = null
    private var page = PAGE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Hud.GLASS_DEEP
        window.navigationBarColor = Hud.GLASS_DEEP
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(28), dp(16), dp(48)) }
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(HudKit.dial(this@HistoryActivity, Glyph.BACK, "Back", hex = true) { finish() }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) })
            addView(Hud.label(HudTextView(context), mono = true, sizeSp = 28f, color = Hud.CYAN).apply { text = "CHATS" })
        })
        now = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Hud.PanelDrawable(this@HistoryActivity); setPadding(dp(18), dp(14), dp(18), dp(12))
        }.also { col.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }) }
        search = EditText(this).apply {
            Hud.label(this, sizeSp = 15f)
            hint = "Search all chats"; setHintTextColor(Hud.TEXT_DIM); background = HudKit.field(this@HistoryActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12)); maxLines = 1; imeOptions = EditorInfo.IME_ACTION_SEARCH
            setRawInputType(android.text.InputType.TYPE_CLASS_TEXT)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) { page = PAGE; look() }
            })
        }
        col.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        state = note("").also { col.addView(it) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { col.addView(it) }
        wipe = HudKit.button(this, "Delete all chats", Glyph.CROSS, Hud.AMBER, solid = false) {
            if (wipe.tag == null) { wipe.tag = true; wipe.glyph = Glyph.WARN; wipe.text = "Tap again: delete all ${log.chats.size}" } else { log.deleteAll(); search.text.clear(); refresh() }
        }
        col.addView(wipe, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        col.addView(note("Chats are kept on this phone only, where no other app can read them; the latest 500 stay. What you ask goes to Gemini with the latest part of the open chat and his notes on the rest. Other chats go along only when you ask about them. Passwords, codes and card numbers are blacked out first."))
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(col) })
        intent.getStringExtra(ABOUT)?.takeIf { it.isNotBlank() }?.let { search.setText(it) }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); search.setText(i.getStringExtra(ABOUT).orEmpty()) }
    override fun onResume() { super.onResume(); log.flush(); log.listen(this); refresh() }
    override fun onPause() { log.unlisten(this); super.onPause() }
    override fun onChat(m: ChatLog.Msg?) { if (m == null) refresh() }
    override fun onState() = open()

    private fun refresh() { open(); look() }

    // ---- the one that is open -------------------------------------------------------------------------

    private var shown: Any? = null
    private fun open() {
        val c = log.chat
        val f = c.fill
        val key = listOf(c.id, c.title, c.notes, f, c.empty)
        if (shown == key) return
        shown = key
        now.removeAllViews()
        now.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.CYAN).apply { text = "◎ OPEN NOW" })
        now.addView(Hud.label(HudTextView(this), sizeSp = 18f).apply { text = if (c.empty) "New chat" else c.name; setPadding(0, dp(4), 0, dp(8)) })
        now.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ContextGauge(context, cells = 20, height = 11f).apply { fill = f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Hud.label(HudTextView(context), mono = true, sizeSp = 12f, color = Hud.CYAN).apply { text = "CONTEXT ${ContextGauge.percent(f)}" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        })
        now.addView(note(when {
            c.empty -> "Nothing said yet. He keeps everything you say here in mind."
            f.noted == 0 -> "${count(f.whole, "exchange")}, all kept in mind word for word."
            else -> "The latest ${count(f.whole, "exchange")} word for word, the ${f.noted} before in his notes. Ask about any of them."
        }))
        if (!c.empty) now.addView(row(chip("New chat", Glyph.PLUS) { log.fresh(); toChat() }, chip("New chat from this", Glyph.NEXT) { tuc.jarvis.carryOn(); toChat() }))
        val send = if (c.empty) null else chip("Share notes", Glyph.SHARE) { share() }
        if (c.notes.text.isBlank()) send?.let { now.addView(row(it)) }
        else {
            val text = Hud.label(HudTextView(this), sizeSp = 13.5f, color = Hud.TEXT_DIM).apply { text = c.notes.text; setLineSpacing(0f, 1.15f); setTextIsSelectable(true); setPadding(dp(2), dp(4), 0, dp(6)); visibility = View.GONE }
            now.addView(row(chip("His notes", Glyph.LIST) { text.visibility = if (text.visibility == View.GONE) View.VISIBLE else View.GONE }, send))
            now.addView(text)
        }
    }

    /** Buttons beside each other; on a narrow screen the last is a swipe away. */
    private fun row(vararg b: View?) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; b.filterNotNull().forEach(::addView) })
    }

    /** The conversation as a page of notes, for another assistant or a person. */
    private fun share() {
        val c = log.chat
        toast("Writing the notes…")
        lifecycleScope.launch {
            val page = withContext(Dispatchers.IO) {
                val taken = NoteKeeper.whole(tuc, c)
                Handoff.page(c.title.ifBlank { taken.title }, taken.text, c.turns, c.messages.firstOrNull()?.time ?: 0, System.currentTimeMillis())
            }
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, page.lineSequence().first().removePrefix("# ")).putExtra(Intent.EXTRA_TEXT, page)
            runCatching { startActivity(Intent.createChooser(send, "Share the notes")) }
        }
    }

    private fun toChat() { startActivity(ChatActivity.intent(this)); finish() }

    // ---- the others -----------------------------------------------------------------------------------

    /** A conversation as found: [text], and the letters of it that were looked for. */
    private data class Hit(val entry: Chats.Entry, val text: String, val match: IntRange?)

    private fun look() {
        looking?.cancel()
        val asked = search.text.toString().trim()
        if (asked.isEmpty()) { show(log.chats.map { Hit(it, it.last, null) }, ""); return }
        looking = lifecycleScope.launch {
            delay(200)
            val hits = withContext(Dispatchers.IO) {
                // "Kahapon", "last week solar panel": the time, and what is left of the words.
                val span = When.of(asked, System.currentTimeMillis())
                val words = if (span == null) asked else When.without(asked)
                val talks = log.others(span, except = 0).associateBy { it.id }
                log.chats.mapNotNull { e ->
                    val t = talks[e.id] ?: return@mapNotNull null
                    if (words.isBlank()) return@mapNotNull Hit(e, e.last, null)
                    val x = Across.find(t.turns.asSequence().flatMap { sequenceOf(it.user, it.jarvis.replace("**", "")) }, words)
                    if (x != null) Hit(e, x.text, x.match) else if (Across.find(sequenceOf(e.title), words) != null) Hit(e, e.last, null) else null
                }
            }
            show(hits, asked)
        }
    }

    private fun show(hits: List<Hit>, asked: String) {
        list.removeAllViews()
        state.text = when {
            asked.isNotEmpty() -> if (hits.isEmpty()) "Nothing found for \"$asked\"." else count(hits.size, "chat") + " found"
            hits.isEmpty() -> "No chats yet. Every chat stays here, also after you start a new one."
            else -> count(hits.size, "chat") + ", the latest first"
        }
        state.setTextColor(if (asked.isNotEmpty() && hits.isEmpty()) Hud.AMBER else Hud.TEXT_DIM)
        var day = ""
        for (h in hits.take(page)) {
            val d = age(h.entry.at)
            if (d != day) { day = d; list.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.CYAN).apply { text = d; setPadding(dp(2), dp(14), 0, dp(2)) }) }
            list.addView(row(h))
        }
        if (hits.size > page) list.addView(chip("Earlier chats", Glyph.LIST) { page += PAGE; show(hits, asked) })
        wipe.tag = null; wipe.glyph = Glyph.CROSS; wipe.text = "Delete all chats"
        wipe.visibility = if (log.chats.isEmpty() || asked.isNotEmpty()) View.GONE else View.VISIBLE
    }

    private fun row(h: Hit) = LinearLayout(this).apply {
        val e = h.entry
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Hud.PanelDrawable(this@HistoryActivity)
        setPadding(dp(16), dp(11), dp(8), dp(11))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        contentDescription = "Open chat: ${e.title}"
        setOnClickListener { if (log.open(e.id)) toChat() else { toast("That chat is gone."); refresh() } }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(Hud.label(HudTextView(context), sizeSp = 15.5f).apply { text = e.title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (h.text.isNotBlank()) addView(Hud.label(HudTextView(context), sizeSp = 13f, color = Hud.TEXT_DIM).apply {
                text = SpannableString(h.text).apply { h.match?.takeIf { it.last < length }?.let { setSpan(ForegroundColorSpan(Hud.AMBER), it.first, it.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }
                maxLines = if (h.match != null) 3 else 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
            })
            addView(Hud.label(HudTextView(context), mono = true, sizeSp = 10f, color = Hud.TEXT_DIM).apply {
                text = (SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(e.at)) + " · " + count(e.count, "message") + if (e.id == log.chat.id) " · open now" else "").uppercase()
                setPadding(0, dp(4), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        val slot = LinearLayout(context)
        var sure = false
        fun button() {
            slot.removeAllViews()
            slot.addView(HudKit.dial(context, if (sure) Glyph.WARN else Glyph.CROSS, if (sure) "Tap again to delete: ${e.title}" else "Delete: ${e.title}", Hud.AMBER) {
                if (sure) { log.delete(e.id); refresh() } else { sure = true; button(); toast("Tap again to delete this chat.") }
            }.apply { active = sure }, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        button()
        addView(slot)
    }

    private fun age(at: Long): String {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (at >= c.timeInMillis) return "TODAY"
        c.add(Calendar.DATE, -1); if (at >= c.timeInMillis) return "YESTERDAY"
        c.add(Calendar.DATE, -6); if (at >= c.timeInMillis) return "LAST 7 DAYS"
        return SimpleDateFormat("MMMM yyyy", Locale.US).format(Date(at)).uppercase()
    }

    private fun count(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"
    private fun chip(t: String, g: Glyph, onClick: () -> Unit) = HudKit.chip(this, t, g, Hud.CYAN, onClick).apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8); topMargin = dp(6) } }
    private fun note(t: String) = Hud.label(HudTextView(this), sizeSp = 14f, color = Hud.TEXT_DIM).apply { text = t; setPadding(0, dp(8), 0, dp(6)) }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val PAGE = 40
        private const val ABOUT = "about"
        /** [about]: what is looked for at once. */
        fun intent(ctx: Context, about: String = ""): Intent = Intent(ctx, HistoryActivity::class.java).putExtra(ABOUT, about).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

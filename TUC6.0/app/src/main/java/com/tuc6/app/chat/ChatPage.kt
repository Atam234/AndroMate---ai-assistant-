package com.tuc6.app.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tuc6.app.R
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.overlay.ButtonDrawable
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.tuc
import com.tuc6.core.agent.Own
import com.tuc6.core.web.Rich

/**
 * The conversation as it is shown, on the chat screen and in the chat head's panel: words, pictures,
 * sources, questions and their buttons. [small]: in the panel, which has less room, and where a text
 * is copied by holding it (Android's own selection needs a screen of the app).
 */
class ChatPage(private val ctx: Context, private val small: Boolean = false, private val welcome: () -> View) {
    private val log get() = ctx.tuc.chat
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(12)) }
    val view = ScrollView(ctx).apply { addView(list); isFillViewport = true; isVerticalScrollBarEnabled = false }
    private val views = HashMap<Long, View>()
    private var shown = -1
    private val step = if (small) 20 else 60
    /** How many of the latest messages are on the page; older ones come with "Earlier messages". */
    private var page = step

    fun onChat(m: ChatLog.Msg?) {
        if (m == null) { render(); return }
        val v = views[m.id]
        if (v != null) {
            // An answer being written grows at the end: stay with it, unless the user scrolled up to read.
            val atEnd = view.scrollY + view.height >= list.height - dp(48)
            bind(v, m)
            if (atEnd) toEnd()
            return
        }
        // A new message at the end: add just it (the whole list is rebuilt only when it was empty or cleared).
        val msgs = log.messages
        if (shown > 0 && msgs.lastOrNull()?.id == m.id && msgs.size == shown + 1) {
            val b = bubble(m); views[m.id] = b; list.addView(b); shown++
            toEnd()
            return
        }
        render()
    }

    /** All of it, new from the start. */
    fun again() { shown = -1; render() }

    fun render() {
        val all = log.messages
        val msgs = all.takeLast(page)
        if (all.size == shown && msgs.all { views.containsKey(it.id) }) { msgs.forEach { m -> views[m.id]?.let { bind(it, m) } }; return }
        list.removeAllViews(); views.clear()
        if (msgs.isEmpty()) list.addView(welcome())
        if (all.size > msgs.size) list.addView(chip("Earlier messages", Glyph.BACK) { page += step; again(); view.post { view.scrollTo(0, 0) } })
        for (m in msgs) { val v = bubble(m); views[m.id] = v; list.addView(v) }
        shown = all.size
        toEnd()
    }

    /** To the last message, without taking the focus from the text box. */
    private fun toEnd() { view.post { view.scrollTo(0, list.height) } }

    private fun bubble(m: ChatLog.Msg): View {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val lp = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) }
        when (m.who) {
            ChatLog.Who.USER -> {
                lp.gravity = Gravity.END; lp.marginStart = dp(48)
                box.background = ButtonDrawable(ctx, Hud.CYAN, solid = true)
                box.setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            ChatLog.Who.TUC -> {
                lp.gravity = Gravity.START; lp.marginEnd = dp(28)
                box.background = Hud.PanelDrawable(ctx)
                box.setPadding(dp(16), dp(12), dp(16), dp(12))
                box.addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 10f, color = Hud.CYAN).apply { text = "JARVIS"; setPadding(0, 0, 0, dp(3)) })
            }
            ChatLog.Who.SYSTEM -> { lp.gravity = Gravity.CENTER_HORIZONTAL; lp.topMargin = dp(4) }
        }
        box.layoutParams = lp
        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; tag = "body" })
        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; tag = "more" })
        // Buttons that do not fit beside each other are a swipe away.
        box.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; tag = "extra" }) })
        bind(box, m)
        return box
    }

    private fun words(m: ChatLog.Msg) = Hud.label(HudTextView(ctx), mono = m.who == ChatLog.Who.SYSTEM, sizeSp = if (m.who == ChatLog.Who.SYSTEM) 11f else if (small) 14.5f else 15.5f,
        color = if (m.who == ChatLog.Who.SYSTEM) Hud.TEXT_DIM else Hud.TEXT).apply { setLineSpacing(0f, 1.12f); if (small) copies(this) else setTextIsSelectable(true) }

    /** The words with the pictures between them. While an answer is being written only what is new changes. */
    private fun fill(body: LinearLayout, m: ChatLog.Msg) {
        val parts = if (m.who == ChatLog.Who.TUC) Rich.parts(Rich.shown(m.text), m.extras.pics.size) else emptyList()
        val all = parts.ifEmpty { listOf(Rich.Part.Words(if (m.who == ChatLog.Who.TUC) "" else m.text)) }
        for ((i, p) in all.withIndex()) {
            val old = body.getChildAt(i)
            when (p) {
                is Rich.Part.Words -> {
                    val t = old as? HudTextView ?: words(m).also { if (old != null) body.removeViewAt(i); body.addView(it, i) }
                    t.text = if (m.who == ChatLog.Who.TUC) Md.render(p.text) else p.text
                }
                is Rich.Part.Pictures -> if (old?.tag != p) {
                    if (old != null) body.removeViewAt(i)
                    body.addView(PictureCards.row(ctx, p.which.map { m.extras.pics[it] }).apply { tag = p }, i)
                }
            }
        }
        while (body.childCount > all.size) body.removeViewAt(all.size)
    }

    /** Under an answer from the web: where it comes from, and, when it was about how to do something, being led through it. */
    private fun fillMore(more: LinearLayout, m: ChatLog.Msg) {
        val writing = log.state == ChatLog.State.THINKING && log.messages.lastOrNull() === m
        val key = if (writing) null else m.extras
        if (more.childCount > 0 && more.getTag(R.id.tuc_extras) == key) return
        more.removeAllViews()
        more.setTag(R.id.tuc_extras, key)
        if (writing || m.extras.empty) return
        val cited = Rich.cited(m.text)
        val from = m.extras.sources.withIndex().filter { it.index + 1 in cited }.ifEmpty { m.extras.sources.withIndex().take(3) }.filter { it.value.host.isNotBlank() }
        if (from.isNotEmpty()) more.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(2)) }
            for ((i, s) in from) row.addView(chip("${i + 1} ${s.host}", null, Hud.TEXT_DIM) { PictureCards.open(context, s.url) }.apply { contentDescription = "Source ${i + 1}: ${s.title}"; setPadding(dp(9), dp(5), dp(9), dp(5)) })
            addView(row)
        })
        m.extras.plan?.let { p ->
            more.addView(HudKit.button(ctx, if (p.place.isBlank()) "Guide me on the screen" else if (p.app.isNotBlank()) "Guide me in ${p.app}" else "Guide me on ${p.place}", Glyph.TARGET, sizeSp = 12.5f) { ctx.tuc.jarvis.guide(p) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(6) })
        }
    }

    private fun bind(v: View, m: ChatLog.Msg) {
        val box = v as LinearLayout
        fill(box.findViewWithTag("body"), m)
        fillMore(box.findViewWithTag("more"), m)
        // Pictures need the room; a line of words does not.
        val wide = if (m.extras.pics.isNotEmpty() || m.extras.plan != null) -1 else -2
        (box.layoutParams as? LinearLayout.LayoutParams)?.let { if (it.width != wide && m.who == ChatLog.Who.TUC) { it.width = wide; it.marginEnd = dp(if (wide == -1) 10 else 28); box.layoutParams = it } }
        val extra = box.findViewWithTag<LinearLayout>("extra")
        extra.removeAllViews()
        m.question?.let {
            extra.addView(chip("Yes, do it", Glyph.CHECK, Hud.CYAN) { log.answer(m, true) })
            extra.addView(chip("No", Glyph.CROSS, Hud.AMBER) { log.answer(m, false) })
        }
        if (m.pick != null) {
            for (o in m.choices) extra.addView(chip(o, if (o == Own.LIVE.title) Glyph.LIVE else Glyph.CHECK, Hud.CYAN) { log.pick(m, o) })
            extra.addView(chip("None", Glyph.CROSS, Hud.AMBER) { log.pick(m, null) })
        }
        m.picked?.let { extra.addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = if (it.isBlank()) "✗ None" else "✓ $it"; setPadding(0, dp(6), 0, 0) }) }
        m.answered?.let { extra.addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = if (it) "✓ Yes" else "✗ No"; setPadding(0, dp(6), 0, 0) }) }
        // Any answer longer than a line can be read aloud, to its end.
        if (m.who == ChatLog.Who.TUC && m.question == null && m.choices.isEmpty() && m.plain.length >= READABLE && !m.text.startsWith("⟳")) {
            val on = ctx.tuc.jarvis.reads(m)
            extra.addView(chip(if (on) "Stop reading" else "Read aloud", if (on) Glyph.STOP else Glyph.SOUND, if (on) Hud.AMBER else Hud.CYAN) { ctx.tuc.jarvis.readAloud(m) })
        }
        if (m.link.isNotBlank()) extra.addView(chip("Open in Google", Glyph.TARGET) { PictureCards.open(ctx, m.link) })
        m.replay?.let { i ->
            extra.addView(chip("Point again on screen", Glyph.POINT) { TucAccessibilityService.instance?.replay(i) })
        }
    }

    /** Held: the words go to the clipboard. */
    private fun copies(t: TextView) = t.setOnLongClickListener {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Jarvis", t.text.toString()))
        Toast.makeText(ctx, "Copied.", Toast.LENGTH_SHORT).show()
        true
    }

    private fun chip(t: String, g: Glyph?, accent: Int = Hud.CYAN, onClick: () -> Unit) = HudKit.chip(ctx, t, g, accent, onClick).apply {
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8); topMargin = dp(6) }
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    companion object { private const val READABLE = 60 }
}

/** Just enough Markdown for chat answers: **bold**, `code`, and "- " lists as bullets. */
object Md {
    private val HANG = (18 * android.content.res.Resources.getSystem().displayMetrics.density).toInt()
    /** "[2]": where it is from. */
    private val SOURCE = Regex("\\[\\d{1,2}(?:, ?\\d{1,2})*]")

    fun render(s: String): CharSequence {
        val out = SpannableStringBuilder()
        val lines = s.lines()
        lines.forEachIndexed { i, raw ->
            var line = raw
            val from = out.length
            if (Regex("^\\s*[-*] ").containsMatchIn(line)) line = line.replaceFirst(Regex("^(\\s*)[-*] "), "$1• ")
            if (Regex("^#{1,4} ").containsMatchIn(line)) line = "**" + line.replaceFirst(Regex("^#{1,4} "), "") + "**"
            var rest = line
            while (rest.isNotEmpty()) {
                val b = Regex("\\*\\*(.+?)\\*\\*").find(rest)
                val c = Regex("`([^`]+)`").find(rest)
                val m = listOfNotNull(b, c).minByOrNull { it.range.first }
                if (m == null) { out.append(rest); break }
                out.append(rest.substring(0, m.range.first))
                val start = out.length
                out.append(m.groupValues[1])
                if (m === b) out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                else out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                rest = rest.substring(m.range.last + 1)
            }
            // The second line of a step or a point starts under its words, not under its number.
            Regex("^\\s*(?:\\d{1,2}\\.|•) ").find(line)?.let { out.setSpan(LeadingMarginSpan.Standard(0, HANG), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            for (c in SOURCE.findAll(out.substring(from))) {
                val a = from + c.range.first; val b = from + c.range.last + 1
                out.setSpan(ForegroundColorSpan(Hud.CYAN), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(0.72f), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (i < lines.lastIndex) out.append('\n')
        }
        return out
    }
}

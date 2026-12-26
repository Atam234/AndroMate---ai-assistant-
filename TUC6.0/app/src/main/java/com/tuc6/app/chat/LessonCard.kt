package com.tuc6.app.chat

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.web.Pictures
import com.tuc6.core.web.Card

/** One picture of a lesson, under the words it explains: as wide as the answer, with its arrows, and what their numbers say below it. */
@SuppressLint("ViewConstructor")
class LessonCard(ctx: Context, small: Boolean, private val onTap: () -> Unit) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val picture = PictureView(ctx, com.tuc6.core.web.Pic(""), tall = if (small) 230 else 300)
    private val legend = Hud.label(HudTextView(ctx), sizeSp = 13f, color = Hud.AMBER)
    private val from = Hud.label(HudTextView(ctx), mono = true, sizeSp = 10f, color = Hud.TEXT_DIM)
    private var card: Card? = null

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt(); bottomMargin = (12 * d).toInt() }
        addView(picture, LayoutParams(-1, -2))
        addView(legend, LayoutParams(-1, -2).apply { topMargin = (4 * d).toInt() })
        addView(from, LayoutParams(-1, -2).apply { topMargin = (3 * d).toInt() })
        setOnClickListener { if (card?.there == true) onTap() }
    }

    fun bind(c: Card) {
        if (c == card) return
        val before = card
        card = c
        visibility = if (c.state == Card.State.NONE) View.GONE else View.VISIBLE
        picture.note = when { c.there -> "LOADING PICTURE"; c.state == Card.State.DRAWING -> "DRAWING A PICTURE"; else -> "FINDING A PICTURE" }
        val points = c.spots.count { it.placed }
        // One arrow says it on the picture; the numbers of several are explained here as well.
        legend.text = if (points > 1) PictureCards.legend(c.spots) else ""
        legend.visibility = if (points > 1) View.VISIBLE else View.GONE
        from.text = if (c.there) PictureCards.from(c.pic, long = true) else ""
        from.visibility = if (from.text.isBlank()) View.GONE else View.VISIBLE
        contentDescription = if (!c.there) picture.note.lowercase().replaceFirstChar { it.uppercase() }
            else "Picture: " + (c.spots.filter { it.placed }.joinToString { it.words }.ifBlank { c.pic.title }.ifBlank { PictureCards.from(c.pic) }) + ". Tap to enlarge."
        if (!c.there) return
        if (before?.pic?.url != c.pic.url) {
            picture.of(c.pic)
            loading = false
            load()
        }
        // The arrows come once the places are sure.
        picture.point(if (c.state == Card.State.DONE) c.spots else emptyList(), lively = before != null)
    }

    private var loading = false
    private fun load() {
        val p = card?.pic ?: return
        if (loading || !near()) return
        loading = true
        PictureCards.load(context, p, Pictures.WIDE) { b ->
            if (card?.pic?.url != p.url) return@load
            loading = false
            if (b != null) { if (near()) picture.show(b) } else if (card?.state == Card.State.DONE) visibility = View.GONE
        }
    }

    // A chat full of lessons has more pictures than a phone has memory: only those near the screen are held.
    private val onScroll = ViewTreeObserver.OnScrollChangedListener { if (card?.there == true) { if (!near()) picture.letGo() else if (picture.empty) load() } }
    private val at = IntArray(2)
    private fun near(): Boolean {
        val h = rootView.height
        if (!isAttachedToWindow || !isLaidOut || h == 0) return true
        getLocationInWindow(at)
        return at[1] + height > -2 * h && at[1] < 3 * h
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnScrollChangedListener(onScroll) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnScrollChangedListener(onScroll); super.onDetachedFromWindow() }
}

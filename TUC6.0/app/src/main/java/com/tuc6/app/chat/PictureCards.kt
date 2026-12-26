package com.tuc6.app.chat

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.overlay.Pointers
import com.tuc6.app.tuc
import com.tuc6.app.web.Pictures
import com.tuc6.core.web.Address
import com.tuc6.core.web.Pic
import com.tuc6.core.web.Spot
import java.util.concurrent.Executors
import kotlin.math.min

/** Pictures inside an answer: HUD frames that fill as the pictures arrive; a tap shows one whole. */
object PictureCards {
    private val crew = Executors.newFixedThreadPool(4) { r -> Thread(r, "tuc-cards").apply { isDaemon = true } }

    /** A picture to be looked at whole: with [spots], the arrows on it, and [words], what it explains. */
    class Item(val pic: Pic, val spots: List<Spot> = emptyList(), val words: String = "")

    /** One picture as wide as the answer, a few side by side, or many as tiles. */
    fun row(ctx: Context, pics: List<Pic>, small: Boolean = false): View {
        val d = ctx.resources.displayMetrics.density
        if (pics.size > 3) return tiles(ctx, pics, small)
        if (pics.size == 1) return card(ctx, pics[0], 0).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt(); bottomMargin = (6 * d).toInt() } }
        val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (p in pics) strip.addView(card(ctx, p, (208 * d).toInt(), pics), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * d).toInt() })
        return HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt(); bottomMargin = (6 * d).toInt() }
        }
    }

    /** All of them at a glance, three in a row; a tap shows one whole, and from there the next. */
    private fun tiles(ctx: Context, pics: List<Pic>, small: Boolean): View {
        val d = ctx.resources.displayMetrics.density
        return Tiles(ctx, 3, ((if (small) 5 else 6) * d).toInt()).apply {
            for (p in pics) {
                val view = PictureView(ctx, p, tall = 0, tile = true).apply {
                    tag = p
                    contentDescription = "Picture: ${p.title.ifBlank { Address.host(p.page) }}. Tap to enlarge."
                    setOnClickListener { whole(ctx, pics.map { Item(it) }, pics.indexOf(p)) }
                }
                addView(view)
                load(ctx, p, Pictures.TILE) { b -> if (b == null) view.visibility = View.GONE else view.show(b) }
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * d).toInt(); bottomMargin = (8 * d).toInt() }
        }
    }

    /** [width] 0: as wide as there is room. [among]: those it is shown with. */
    private fun card(ctx: Context, p: Pic, width: Int, among: List<Pic> = listOf(p)): View {
        val d = ctx.resources.displayMetrics.density
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; tag = p }
        val view = PictureView(ctx, p, tall = if (width == 0) 260 else 150)
        box.addView(view, LinearLayout.LayoutParams(if (width == 0) -1 else width, -2))
        val words = p.title.ifBlank { p.near }.replace("**", "")
        box.addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 10f, color = Hud.TEXT_DIM).apply {
            text = listOf(words.take(70), Address.host(p.page)).filter { it.isNotBlank() }.joinToString("\n")
            maxLines = 3
            setPadding((2 * d).toInt(), (3 * d).toInt(), 0, 0)
        }, LinearLayout.LayoutParams(if (width == 0) -1 else width, -2))
        box.contentDescription = "Picture: ${words.ifBlank { Address.host(p.page) }}. Tap to enlarge."
        box.setOnClickListener { whole(ctx, among.map { Item(it) }, among.indexOf(p)) }
        load(ctx, p, Pictures.WIDE) { b -> if (b == null) box.visibility = View.GONE else view.show(b) }
        return box
    }

    internal fun load(ctx: Context, p: Pic, width: Int, then: (Bitmap?) -> Unit) {
        val pictures = ctx.tuc.pictures
        pictures.cached(p, width)?.let { then(it); return }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        crew.execute { val b = runCatching { pictures.get(p, width) }.getOrNull(); main.post { then(b) } }
    }

    /**
     * The whole picture, to look at closely (two fingers, or a double tap), with what it explains and
     * the page it is from; a swipe brings the next. [play]: Jarvis explains each one aloud and goes on
     * to the next by himself, as in a lesson.
     */
    fun whole(ctx: Context, items: List<Item>, at: Int, play: Boolean = false) {
        if (items.isEmpty()) return
        var i = at.coerceIn(items.indices)
        val d = ctx.resources.displayMetrics.density
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        if (ctx.floating) { ctx.tuc.head.windowType?.let { dialog.window?.setType(it) }; whole = java.lang.ref.WeakReference(dialog) }
        val zoom = ZoomView(ctx)
        val root = FrameLayout(ctx).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(zoom, FrameLayout.LayoutParams(-1, -1)) }
        val foot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Hud.PanelDrawable(ctx, deep = true)
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ -> zoom.bottom0 = top }
        }
        val lesson = items.any { it.words.isNotBlank() }
        var playing = play
        // Whatever was being said for a picture that is no longer shown does not count.
        var turn = 0
        lateinit var show: (Int) -> Unit
        fun tell() {
            val mine = ++turn
            val it = items[i]
            val since = android.os.SystemClock.uptimeMillis()
            val said = (listOf(it.words) + it.spots.filter { s -> s.placed && s.say.isNotBlank() }.map { s -> s.say }).filter { w -> w.isNotBlank() }.joinToString(". ").replace("..", ".")
            ctx.tuc.jarvis.tell(said) {
                // With no voice on the phone there is still time to read it.
                main.postDelayed({
                    if (mine != turn || !playing) return@postDelayed
                    if (i < items.lastIndex) show(i + 1) else { playing = false; show(i) }
                }, maxOf(700L, LEAST_MS - (android.os.SystemClock.uptimeMillis() - since)))
            }
        }
        fun hush() { turn++; ctx.tuc.jarvis.hushed() }
        show = { to ->
            val moved = to.coerceIn(items.indices) != i || zoom.tag == null
            i = to.coerceIn(items.indices); zoom.tag = i
            val it = items[i]; val p = it.pic
            foot.removeAllViews()
            foot.addView(Hud.label(HudTextView(ctx), sizeSp = if (lesson) 15f else 13f).apply {
                text = Md.render(it.words.ifBlank { p.title.ifBlank { p.near }.replace("**", "") }); maxLines = if (lesson) 9 else 3; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val points = it.spots.filter { s -> s.placed }
            if (points.size > 1) foot.addView(Hud.label(HudTextView(ctx), sizeSp = 13f, color = Hud.AMBER).apply { text = legend(it.spots); setPadding(0, (5 * d).toInt(), 0, 0) })
            fun row() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, (8 * d).toInt(), 0, 0) }
            fun beside() = LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * d).toInt() }
            if (items.size > 1) foot.addView(row().apply {
                addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 12f, color = Hud.CYAN).apply { text = "${i + 1} / ${items.size}" }, LinearLayout.LayoutParams(0, -2, 1f))
                if (i > 0) addView(HudKit.chip(ctx, "Back", Glyph.BACK) { show(i - 1) }, beside())
                if (i < items.lastIndex) addView(HudKit.chip(ctx, "Next", Glyph.NEXT) { show(i + 1) }, beside())
            })
            foot.addView(row().apply {
                if (lesson) addView(HudKit.chip(ctx, if (playing) "Pause" else "Play", if (playing) Glyph.PAUSE else Glyph.PLAY, Hud.AMBER) { playing = !playing; if (!playing) hush(); show(i); if (playing) tell() }, beside())
                if (p.page.isNotBlank()) addView(HudKit.chip(ctx, if (lesson) Address.host(p.page).take(22) else "Open ${Address.host(p.page)}", Glyph.POINT) { open(ctx, p.page) }.apply { contentDescription = "Open ${Address.host(p.page)}" }, beside())
                else if (p.svg.isNotBlank()) addView(Hud.label(HudTextView(ctx), mono = true, sizeSp = 10f, color = Hud.TEXT_DIM).apply { text = from(p) }, beside())
                addView(HudKit.chip(ctx, "Close", Glyph.CROSS, Hud.AMBER) { dialog.dismiss() }, beside())
            })
            if (moved) {
                zoom.show(ctx.tuc.pictures.cached(p, Pictures.WIDE) ?: ctx.tuc.pictures.cached(p, Pictures.TILE)) // that one until the whole one is there
                zoom.point(it.spots)
                load(ctx, p, if (p.svg.isBlank()) 2 * Pictures.WIDE else Pictures.WIDE) { b -> if (b != null && items[i] === it) zoom.show(b) }
                if (playing) tell()
            }
        }
        zoom.onSwipe = { by -> if (i + by in items.indices) show(i + by) }
        root.addView(foot, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { val m = (12 * d).toInt(); setMargins(m, m, m, m) })
        dialog.setContentView(root)
        dialog.setOnDismissListener { if (playing) { playing = false; hush() } else turn++ }
        runCatching { dialog.show() }.onFailure { return open(ctx, items[i].pic.page.ifBlank { items[i].pic.url }) }
        show(i)
    }

    /** "1 Dito pumindot": what the numbers on a picture mean. */
    internal fun legend(spots: List<Spot>) = spots.withIndex().filter { it.value.placed }.joinToString("\n") { "${it.index + 1} ▸ ${it.value.words}" }
    /** A picture is shown at least this long while the lesson plays. */
    private const val LEAST_MS = 3_500L

    /** The picture that is shown whole over the panel; it goes with it. */
    private var whole: java.lang.ref.WeakReference<Dialog>? = null
    val showing: Boolean get() = whole?.get()?.isShowing == true
    fun dismiss() { whole?.get()?.let { runCatching { it.dismiss() } }; whole = null }

    /** Shown in the chat head's panel, not on a screen of the app. */
    private val Context.floating: Boolean get() = generateSequence(this) { (it as? android.content.ContextWrapper)?.baseContext }.none { it is android.app.Activity }

    fun open(ctx: Context, url: String) {
        if (ctx.floating) { dismiss(); ctx.tuc.chat.close() } // the page comes up behind the panel
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(ctx, "No browser on this phone.", Toast.LENGTH_SHORT).show() }
    }

    /** A drawn picture says so: the real thing may look a little different. */
    internal fun from(p: Pic, long: Boolean = false) = if (p.svg.isNotBlank()) "Drawn by Jarvis" + (if (long) ": the real one may look different" else "") else Address.host(p.page)
}

/** Pictures of one size, [cols] in a row. One that never came leaves no hole. */
@SuppressLint("ViewConstructor")
class Tiles(ctx: Context, private val cols: Int, private val gap: Int) : android.view.ViewGroup(ctx) {
    private val there get() = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
    private fun side(w: Int) = (w - gap * (cols - 1)) / cols
    private fun high(w: Int) = side(w) * 3 / 4

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val all = there
        for (v in all) v.measure(MeasureSpec.makeMeasureSpec(side(w), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high(w), MeasureSpec.EXACTLY))
        val rows = (all.size + cols - 1) / cols
        setMeasuredDimension(w, if (rows == 0) 0 else rows * high(w) + (rows - 1) * gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = side(r - l); val h = high(r - l)
        there.forEachIndexed { i, v -> val x = i % cols * (w + gap); val y = i / cols * (h + gap); v.layout(x, y, x + w, y + h) }
    }
}

/** One picture in a chamfered HUD frame, in its own shape, or filling a [tile]; while it is on its way, the frame alone. */
@SuppressLint("ViewConstructor")
class PictureView(ctx: Context, private var p: Pic, private val tall: Int, private val tile: Boolean = false) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var bitmap: Bitmap? = null
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * d; color = Hud.CYAN }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(28, 0, 229, 255) }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Hud.TEXT_DIM; textSize = 10 * d; typeface = Hud.MONO; textAlign = Paint.Align.CENTER }

    private val pointers by lazy { Pointers(ctx) }
    private var spots: List<Spot> = emptyList()
    private var arrived = 1f
    private var arriving: android.animation.ValueAnimator? = null
    /** What it says while there is no picture. */
    var note: String = if (tile) "LOADING" else "LOADING PICTURE"
        set(v) { field = v; invalidate() }

    /** Height by width of the picture; kept when it is let go, so that nothing moves. */
    private var shape = 0f

    fun show(b: Bitmap) { bitmap = b; val was = shape; shape = b.height / b.width.toFloat(); if (was != shape) requestLayout(); invalidate() }
    fun of(p: Pic) { if (p != this.p) { this.p = p; bitmap = null; shape = 0f; requestLayout() } }
    val empty get() = bitmap == null
    /** Far away on the page: its memory is needed for others. */
    fun letGo() { bitmap = null; invalidate() }

    /** Points at [spots] on it; [lively]: the arrows fly in. */
    fun point(spots: List<Spot>, lively: Boolean) {
        if (spots == this.spots) return
        this.spots = spots
        arriving?.cancel()
        if (lively && isAttachedToWindow) arriving = android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; addUpdateListener { arrived = it.animatedValue as Float; invalidate() }; start() }
        else { arrived = 1f; invalidate() }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); arriving?.cancel(); arrived = 1f }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (tile) { setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec)); return }
        val w = MeasureSpec.getSize(widthMeasureSpec).takeIf { MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED } ?: (208 * d).toInt()
        val shape = if (shape > 0) shape else if (p.w > 0 && p.h > 0) p.h / p.w.toFloat() else 0.6f
        setMeasuredDimension(w, min((w * shape).toInt(), (tall * d).toInt()).coerceAtLeast((60 * d).toInt()))
    }

    override fun onDraw(c: Canvas) {
        val box = RectF(d, d, width - d, height - d)
        val path = Hud.chamfer(box, 9 * d)
        c.drawPath(path, fill)
        val b = bitmap
        if (b == null) c.drawText(note, box.centerX(), box.centerY(), words)
        else {
            // Whole, never cut: on a screenshot the button may be at the very edge. (A tile is only there to be tapped.)
            val x = box.width() / b.width; val y = box.height() / b.height
            val k = if (tile) maxOf(x, y) else min(x, y)
            val w = b.width * k; val h = b.height * k
            c.save(); c.clipPath(path)
            val at = RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2)
            c.drawBitmap(b, null, at, smooth)
            if (!tile) pointers.draw(c, at, box, spots, arrived)
            c.restore()
        }
        c.drawPath(path, edge)
    }
}

/** A picture that two fingers make bigger and one moves. */
class ZoomView(ctx: Context) : View(ctx) {
    private var bitmap: Bitmap? = null
    private val m = Matrix()
    private var scale = 1f
    private var least = 1f
    private var placed = false
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    /** A swipe while the picture is as small as it gets: 1 for the next, -1 for the one before. */
    var onSwipe: (Int) -> Unit = {}

    private val pointers = Pointers(ctx)
    private var spots: List<Spot> = emptyList()
    private var arrived = 1f
    private var arriving: android.animation.ValueAnimator? = null
    /** The words stand below this. */
    var bottom0 = 0
        set(v) { if (v != field) { field = v; if (scale <= least * 1.05f) placed = false; invalidate() } }
    private val room get() = if (bottom0 > 0) bottom0 else height

    fun show(b: Bitmap?) { bitmap = b; placed = false; invalidate() }

    /** Points at [spots], the arrows flying in. */
    fun point(spots: List<Spot>) {
        this.spots = spots
        arriving?.cancel()
        arriving = android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; addUpdateListener { arrived = it.animatedValue as Float; invalidate() }; start() }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); arriving?.cancel() }

    private fun place() {
        val b = bitmap ?: return
        if (width == 0) return
        least = min(width / b.width.toFloat(), room * 0.94f / b.height)
        scale = least
        m.setScale(least, least)
        m.postTranslate((width - b.width * least) / 2, (room - b.height * least) / 2)
        placed = true
    }

    private fun zoom(by: Float, x: Float, y: Float) {
        val to = (scale * by).coerceIn(least, least * 8)
        m.postScale(to / scale, to / scale, x, y)
        scale = to
        if (scale == least) place()
        invalidate()
    }

    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { zoom(g.scaleFactor, g.focusX, g.focusY); return true }
    })
    private val drag = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale > least) { m.postTranslate(-dx, -dy); invalidate() }
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (scale > least * 1.05f || kotlin.math.abs(vx) < 2 * kotlin.math.abs(vy) || kotlin.math.abs(e2.x - (e1?.x ?: e2.x)) < width / 6f) return false
            onSwipe(if (vx < 0) 1 else -1)
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoom(if (scale > least * 1.5f) 0.01f else 3f, e.x, e.y); return true }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); if (!pinch.isInProgress) drag.onTouchEvent(e); return true }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { placed = false }
    override fun onDraw(c: Canvas) {
        if (!placed) place()
        val b = bitmap ?: return
        c.drawBitmap(b, m, smooth)
        val at = RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()).also { m.mapRect(it) }
        pointers.draw(c, at, RectF(0f, 0f, width.toFloat(), room.toFloat()), spots, arrived, big = true)
    }
}

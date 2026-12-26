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
import com.tuc6.app.tuc
import com.tuc6.core.web.Address
import com.tuc6.core.web.Pic
import java.util.concurrent.Executors
import kotlin.math.min

/** Pictures inside an answer: HUD frames that fill as the pictures arrive; a tap shows one whole. */
object PictureCards {
    private val crew = Executors.newFixedThreadPool(4) { r -> Thread(r, "tuc-cards").apply { isDaemon = true } }

    /** One picture as wide as the answer, or several side by side. */
    fun row(ctx: Context, pics: List<Pic>): View {
        val d = ctx.resources.displayMetrics.density
        if (pics.size == 1) return card(ctx, pics[0], 0).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt(); bottomMargin = (6 * d).toInt() } }
        val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (p in pics) strip.addView(card(ctx, p, (208 * d).toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * d).toInt() })
        return HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt(); bottomMargin = (6 * d).toInt() }
        }
    }

    /** [width] 0: as wide as there is room. */
    private fun card(ctx: Context, p: Pic, width: Int): View {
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
        box.setOnClickListener { whole(ctx, p) }
        load(ctx, p, WIDE) { b -> if (b == null) box.visibility = View.GONE else view.show(b) }
        return box
    }

    private fun load(ctx: Context, p: Pic, width: Int, then: (Bitmap?) -> Unit) {
        val pictures = ctx.tuc.pictures
        pictures.cached(p, width)?.let { then(it); return }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        crew.execute { val b = runCatching { pictures.get(p, width) }.getOrNull(); main.post { then(b) } }
    }

    /** The whole picture, to look at closely (two fingers, or a double tap), with the page it is from. */
    fun whole(ctx: Context, p: Pic) {
        val d = ctx.resources.displayMetrics.density
        val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        if (ctx.floating) { ctx.tuc.head.windowType?.let { dialog.window?.setType(it) }; whole = java.lang.ref.WeakReference(dialog) }
        val zoom = ZoomView(ctx)
        val root = FrameLayout(ctx).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(zoom, FrameLayout.LayoutParams(-1, -1)) }
        val foot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Hud.PanelDrawable(ctx, deep = true)
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            addView(Hud.label(HudTextView(ctx), sizeSp = 13f).apply { text = p.title.ifBlank { p.near }.replace("**", ""); maxLines = 3 })
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, (8 * d).toInt(), 0, 0) }
            if (p.page.isNotBlank()) row.addView(HudKit.chip(ctx, "Open ${Address.host(p.page)}", Glyph.POINT) { open(ctx, p.page) })
            row.addView(HudKit.chip(ctx, "Close", Glyph.CROSS, Hud.AMBER) { dialog.dismiss() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * d).toInt() })
            addView(row)
        }
        root.addView(foot, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { val m = (12 * d).toInt(); setMargins(m, m, m, m) })
        dialog.setContentView(root)
        runCatching { dialog.show() }.onFailure { return open(ctx, p.page.ifBlank { p.url }) }
        load(ctx, p, 2 * WIDE) { b -> if (b != null) zoom.show(b) }
    }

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

    private const val WIDE = 900
}

/** One picture in a chamfered HUD frame, in its own shape; while it is on its way, the frame alone. */
@SuppressLint("ViewConstructor")
class PictureView(ctx: Context, private val p: Pic, private val tall: Int) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var bitmap: Bitmap? = null
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * d; color = Hud.CYAN }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(28, 0, 229, 255) }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Hud.TEXT_DIM; textSize = 10 * d; typeface = Hud.MONO; textAlign = Paint.Align.CENTER }

    fun show(b: Bitmap) { bitmap = b; requestLayout(); invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).takeIf { MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED } ?: (208 * d).toInt()
        val b = bitmap
        val shape = if (b != null) b.height / b.width.toFloat() else if (p.w > 0 && p.h > 0) p.h / p.w.toFloat() else 0.6f
        setMeasuredDimension(w, min((w * shape).toInt(), (tall * d).toInt()).coerceAtLeast((60 * d).toInt()))
    }

    override fun onDraw(c: Canvas) {
        val box = RectF(d, d, width - d, height - d)
        val path = Hud.chamfer(box, 9 * d)
        c.drawPath(path, fill)
        val b = bitmap
        if (b == null) c.drawText("LOADING PICTURE", box.centerX(), box.centerY(), words)
        else {
            // Whole, never cut: on a screenshot the button may be at the very edge.
            val k = min(box.width() / b.width, box.height() / b.height)
            val w = b.width * k; val h = b.height * k
            c.save(); c.clipPath(path)
            c.drawBitmap(b, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), smooth)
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

    fun show(b: Bitmap) { bitmap = b; placed = false; invalidate() }

    private fun place() {
        val b = bitmap ?: return
        if (width == 0) return
        least = min(width / b.width.toFloat(), height * 0.8f / b.height)
        scale = least
        m.setScale(least, least)
        m.postTranslate((width - b.width * least) / 2, (height * 0.86f - b.height * least) / 2)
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
        override fun onDoubleTap(e: MotionEvent): Boolean { zoom(if (scale > least * 1.5f) 0.01f else 3f, e.x, e.y); return true }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); if (!pinch.isInProgress) drag.onTouchEvent(e); return true }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { placed = false }
    override fun onDraw(c: Canvas) { if (!placed) place(); bitmap?.let { c.drawBitmap(it, m, smooth) } }
}

package com.tuc6.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.DynamicDrawableSpan
import android.text.style.ImageSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The HUD's controls: chamfered glass buttons with a glowing edge that light up when pressed,
 * round dials with turning rings, and text whose symbols (✓ ⚠ ⚡ ● …) are drawn as TUC's own
 * glyphs instead of emoji.
 */
object HudKit {
    /** A full button: chamfered glass, glowing edge, a glyph and an upper-case mono label. */
    fun button(ctx: Context, label: String, glyph: Glyph? = null, accent: Int = Hud.CYAN, solid: Boolean = true,
               sizeSp: Float = 13f, onClick: () -> Unit): HudButton = HudButton(ctx).apply {
        Hud.label(this, mono = true, sizeSp = sizeSp, color = accent)
        background = ButtonDrawable(ctx, accent, solid)
        this.glyph = glyph
        text = label
        gravity = Gravity.CENTER
        val d = ctx.resources.displayMetrics.density
        setPadding((16 * d).toInt(), (13 * d).toInt(), (16 * d).toInt(), (13 * d).toInt())
        compoundDrawablePadding = (9 * d).toInt()
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onClick() }
    }

    /** A smaller button for rows of choices: lighter glass, tighter padding. */
    fun chip(ctx: Context, label: String, glyph: Glyph? = null, accent: Int = Hud.CYAN, onClick: () -> Unit): HudButton =
        button(ctx, label, glyph, accent, solid = false, sizeSp = 11f, onClick = onClick).apply {
            val d = ctx.resources.displayMetrics.density
            setPadding((12 * d).toInt(), (9 * d).toInt(), (14 * d).toInt(), (9 * d).toInt())
            compoundDrawablePadding = (7 * d).toInt()
        }

    /** A round control with a glyph: a ring of ticks and a turning segmented ring ([HudDial.active]). */
    fun dial(ctx: Context, glyph: Glyph, desc: String, accent: Int = Hud.CYAN, hex: Boolean = false, onClick: () -> Unit) =
        HudDial(ctx, glyph, accent, hex).apply {
            contentDescription = desc
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onClick() }
        }

    /** A check box drawn as a small chamfered HUD square with a glowing check. */
    fun check(cb: CheckBox): CheckBox = cb.apply {
        buttonDrawable = CheckDrawable(context)
        val d = context.resources.displayMetrics.density
        setPadding((10 * d).toInt(), (6 * d).toInt(), 0, (6 * d).toInt())
        typeface = Hud.SANS; textSize = 14.5f
    }

    /** An input field's frame: the same glass and edge as a button, brighter while it has focus. */
    fun field(ctx: Context): Drawable = ButtonDrawable(ctx, Hud.CYAN, solid = false, field = true)
}

/** A TextView that draws TUC's glyphs in place of the symbols in its text. */
open class HudTextView(ctx: Context) : AppCompatTextView(ctx) {
    override fun setText(text: CharSequence?, type: BufferType?) {
        super.setText(if (text.isNullOrEmpty()) text else HudText.iconize(text, this), type)
    }
}

/** A HUD button: presses in a little, upper-case label, an optional glyph before it. */
class HudButton(ctx: Context) : HudTextView(ctx) {
    var glyph: Glyph? = null
        set(v) {
            field = v
            val size = (textSize * 1.35f).toInt()
            setCompoundDrawables(v?.let { g -> GlyphDrawable(g, size) { currentTextColor }.apply { setBounds(0, 0, size, size) } }, null, null, null)
        }

    override fun setText(text: CharSequence?, type: BufferType?) {
        super.setText(text?.toString()?.uppercase(), type)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        val s = if (isPressed) 0.96f else 1f
        animate().scaleX(s).scaleY(s).setDuration(90).start()
    }
}

/** Symbols in text, drawn as glyphs. */
object HudText {
    private val TOKENS: List<Pair<String, Glyph>> = listOf(
        "❚❚" to Glyph.PAUSE, "🎙" to Glyph.MIC, "📷" to Glyph.CAMERA, "🎓" to Glyph.TEACH, "📘" to Glyph.TEACH,
        "⚡" to Glyph.BOLT, "⚠" to Glyph.WARN, "⛔" to Glyph.BLOCK, "✓" to Glyph.CHECK, "✗" to Glyph.CROSS,
        "⟳" to Glyph.SPIN, "⚙" to Glyph.GEAR, "●" to Glyph.DOT, "○" to Glyph.RING, "■" to Glyph.STOP,
        "▶" to Glyph.PLAY, "◀" to Glyph.BACK, "↗" to Glyph.POINT, "♪" to Glyph.SOUND, "＋" to Glyph.PLUS,
        "≋" to Glyph.LIVE, "☰" to Glyph.LIST, "◎" to Glyph.TARGET, "➤" to Glyph.SEND, "⏭" to Glyph.NEXT, "⏮" to Glyph.BACK,
    ).sortedByDescending { it.first.length }

    fun iconize(text: CharSequence, tv: TextView): CharSequence {
        val s = text.toString()
        if (TOKENS.none { s.contains(it.first) }) return text
        val out = SpannableStringBuilder(text)
        val size = (tv.textSize * 1.15f).toInt().coerceAtLeast(8)
        var i = 0
        while (i < s.length) {
            val hit = TOKENS.firstOrNull { s.startsWith(it.first, i) }
            if (hit == null) { i++; continue }
            var end = i + hit.first.length
            if (end < s.length && s[end] == '\uFE0F') end++ // the emoji presentation selector goes too
            val g = hit.second
            val d = GlyphDrawable(g, size) { Glyphs.tone(g, tv.currentTextColor) }.apply { setBounds(0, 0, size, size) }
            out.setSpan(ImageSpan(d, DynamicDrawableSpan.ALIGN_CENTER), i, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = end
        }
        return out
    }
}

/**
 * Button glass: a chamfered plate with a light gradient, faint scan lines, a highlight along the top,
 * a glowing edge and bright ticks on the two whole corners. Pressed (or focused, for a field) it
 * fills with light and the glow widens.
 */
class ButtonDrawable(ctx: Context, private val accent: Int, private val solid: Boolean, private val field: Boolean = false) : Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private var lit = false
    private var enabled = true
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scan = Paint().apply { color = Color.argb(12, 255, 255, 255) }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255); strokeWidth = d }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * d }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f * d; strokeCap = Paint.Cap.SQUARE }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val on = android.R.attr.state_pressed in state || (field && android.R.attr.state_focused in state)
        val en = android.R.attr.state_enabled in state || state.isEmpty()
        if (on == lit && en == enabled) return false
        lit = on; enabled = en; invalidateSelf(); return true
    }

    override fun draw(canvas: Canvas) {
        val b = RectF(bounds).apply { inset(1.5f * d, 1.5f * d) }
        if (b.width() <= 0 || b.height() <= 0) return
        val cut = min(b.height() * 0.32f, 11 * d)
        val path = Hud.chamfer(b, cut)
        val k = if (enabled) 1f else 0.4f
        val top = ((if (solid) 64 else 24) + if (lit) 70 else 0) * k
        val bottom = ((if (solid) 16 else 6) + if (lit) 30 else 0) * k
        fill.shader = LinearGradient(0f, b.top, 0f, b.bottom, tint(top.toInt()), tint(bottom.toInt()), Shader.TileMode.CLAMP)
        canvas.drawPath(path, fill)
        canvas.save(); canvas.clipPath(path)
        var y = b.top + 2 * d
        while (y < b.bottom) { canvas.drawRect(b.left, y, b.right, y + 1f, scan); y += 3 * d }
        canvas.restore()
        canvas.drawLine(b.left + cut + 2 * d, b.top + 2.2f * d, b.right - 4 * d, b.top + 2.2f * d, shine)
        edge.color = tint(((if (solid || lit) 255 else 170) * k).toInt())
        edge.setShadowLayer((if (lit) 9 else 4) * d, 0f, 0f, accent)
        canvas.drawPath(path, edge)
        tick.color = tint((255 * k).toInt())
        val t = min(8 * d, b.height() * 0.3f)
        canvas.drawLine(b.right - t, b.top, b.right, b.top, tick); canvas.drawLine(b.right, b.top, b.right, b.top + t, tick)
        canvas.drawLine(b.left, b.bottom - t, b.left, b.bottom, tick); canvas.drawLine(b.left, b.bottom, b.left + t, b.bottom, tick)
    }

    private fun tint(a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(accent), Color.green(accent), Color.blue(accent))

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A check box's mark: a chamfered square, lit with a check when checked. */
class CheckDrawable(ctx: Context) : Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private var checked = false
    private var pressed = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * d; color = Hud.CYAN }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val c = android.R.attr.state_checked in state; val p = android.R.attr.state_pressed in state
        if (c == checked && p == pressed) return false
        checked = c; pressed = p; invalidateSelf(); return true
    }

    override fun draw(canvas: Canvas) {
        val s = 20 * d
        val b = RectF(bounds.exactCenterX() - s / 2, bounds.exactCenterY() - s / 2, bounds.exactCenterX() + s / 2, bounds.exactCenterY() + s / 2)
        val path = Hud.chamfer(b, 5 * d)
        fill.color = Color.argb(if (checked) 90 else if (pressed) 60 else 22, 0, 229, 255)
        canvas.drawPath(path, fill)
        edge.setShadowLayer(if (checked) 6 * d else 2 * d, 0f, 0f, Hud.CYAN)
        canvas.drawPath(path, edge)
        if (checked) Glyphs.draw(canvas, Glyph.CHECK, b.centerX(), b.centerY(), s * 0.8f, Hud.TEXT)
    }

    override fun getIntrinsicWidth() = (26 * d).toInt()
    override fun getIntrinsicHeight() = (26 * d).toInt()
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * A round control: an outer ring of ticks, a segmented ring that turns while [active], and a glass
 * disc with the glyph. With [hex] it is a smaller hexagon frame, for the header.
 */
class HudDial(ctx: Context, glyph: Glyph, accent: Int = Hud.CYAN, private val hex: Boolean = false) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    var glyph: Glyph = glyph
        set(v) { field = v; invalidate() }
    var accent: Int = accent
        set(v) { field = v; invalidate() }
    var active = false
        set(v) {
            if (field == v) return
            field = v
            if (v) spin.start() else { spin.cancel(); phase = 0f }
            invalidate()
        }
    /** How loud the voice is (0..1): while [active], a halo round the dial breathes with it. */
    var level = 0f
        set(v) { field = v; if (active) invalidate() }
    private var phase = 0f
    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2200; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)

    init { isClickable = true; isFocusable = true }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = ((if (hex) 42 else 52) * d).toInt()
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
    }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    override fun onDetachedFromWindow() { spin.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f - 2 * d
        val lit = isPressed || active
        if (hex) drawHex(c, cx, cy, r, lit) else drawDial(c, cx, cy, r, lit)
    }

    private fun drawDial(c: Canvas, cx: Float, cy: Float, r: Float, lit: Boolean) {
        ring.strokeWidth = 1f * d; ring.color = tint(110); ring.clearShadowLayer()
        for (k in 0 until 48) {
            val a = Math.toRadians(k * 7.5); val len = if (k % 4 == 0) 3.5f * d else 1.6f * d
            c.drawLine(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat(), cx + (r - len) * cos(a).toFloat(), cy + (r - len) * sin(a).toFloat(), ring)
        }
        val rr = r - 6 * d
        if (active && level > 0.05f) {
            disc.shader = RadialGradient(cx, cy, r, intArrayOf(tint(0), tint((60 + 170 * level).toInt()), tint(0)), floatArrayOf(0.45f, 0.45f + 0.4f * level, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, disc)
        }
        ring.strokeWidth = 2.2f * d; ring.color = tint(if (lit) 255 else 200)
        ring.setShadowLayer((if (lit) 8 else 3) * d, 0f, 0f, accent)
        val box = RectF(cx - rr, cy - rr, cx + rr, cy + rr)
        for (k in 0 until 3) c.drawArc(box, phase + k * 120f + 10f, 86f, false, ring)
        val dr = r - 10 * d
        disc.shader = RadialGradient(cx, cy - dr * 0.3f, dr * 1.3f, tint(if (lit) 120 else 70), tint(10), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, dr, disc)
        ring.strokeWidth = 1f * d; ring.color = tint(150); ring.clearShadowLayer()
        c.drawCircle(cx, cy, dr, ring)
        Glyphs.draw(c, glyph, cx, cy, dr * 1.05f, if (lit) Hud.TEXT else accent)
    }

    private fun drawHex(c: Canvas, cx: Float, cy: Float, r: Float, lit: Boolean) {
        val p = Path()
        for (k in 0 until 6) {
            val a = Math.toRadians(k * 60.0 + 30.0)
            val x = cx + r * cos(a).toFloat(); val y = cy + r * sin(a).toFloat()
            if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        disc.shader = null; disc.color = tint(if (lit) 90 else 26)
        c.drawPath(p, disc)
        ring.strokeWidth = 1.2f * d; ring.color = tint(if (lit) 255 else 190)
        ring.setShadowLayer((if (lit) 8 else 3) * d, 0f, 0f, accent)
        c.drawPath(p, ring)
        Glyphs.draw(c, glyph, cx, cy, r * 0.95f, if (lit) Hud.TEXT else accent)
    }

    private fun tint(a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(accent), Color.green(accent), Color.blue(accent))
}

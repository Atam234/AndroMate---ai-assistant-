package com.tuc6.app.overlay

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import java.util.EnumMap
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** TUC's own line icons, drawn in light like the rest of the HUD (no emoji, no icon font). */
enum class Glyph {
    MIC, SEND, GEAR, PLUS, CAMERA, TARGET, LIST, TEACH, LIVE, STOP, CHECK, CROSS, WARN, BOLT, SPIN, POINT,
    BACK, NEXT, PLAY, PAUSE, SOUND, MUTE, POWER, DOT, RING, BLOCK, KEY, BELL, BATTERY, PERSON, SHIELD, READ, LOAD, BUBBLE, WIDEN, SHRINK, MEMORY, HISTORY, SHARE,
}

/**
 * Every glyph is a set of strokes and fills in a unit box centred on 0 (y down), scaled to the size
 * asked for. A wide faint stroke under the sharp one gives the glow of a projected display.
 */
object Glyphs {
    private class Shape(val stroke: Path = Path(), val fill: Path = Path())

    private val cache = EnumMap<Glyph, Shape>(Glyph::class.java)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val m = Matrix()
    private val tmp = Path()

    /** Draws [g] centred on ([cx], [cy]) in a box [size] wide. Call on the main thread. */
    fun draw(c: Canvas, g: Glyph, cx: Float, cy: Float, size: Float, color: Int, glow: Boolean = true) {
        val s = cache.getOrPut(g) { shape(g) }
        m.setScale(size, size); m.postTranslate(cx, cy)
        val w = (size * 0.085f).coerceAtLeast(1.4f)
        if (glow) {
            line.color = color; line.alpha = 55; line.strokeWidth = w * 3.2f
            tmp.reset(); s.stroke.transform(m, tmp); c.drawPath(tmp, line)
            tmp.reset(); s.fill.transform(m, tmp); c.drawPath(tmp, line)
        }
        line.color = color; line.strokeWidth = w
        tmp.reset(); s.stroke.transform(m, tmp); c.drawPath(tmp, line)
        solid.color = color
        tmp.reset(); s.fill.transform(m, tmp); c.drawPath(tmp, solid)
    }

    private fun shape(g: Glyph): Shape = Shape().apply {
        val st = stroke; val fl = fill
        when (g) {
            Glyph.MIC -> {
                st.addRoundRect(RectF(-0.13f, -0.44f, 0.13f, 0.08f), 0.13f, 0.13f, Path.Direction.CW)
                st.addArc(RectF(-0.28f, -0.2f, 0.28f, 0.24f), 0f, 180f)
                seg(st, 0f, 0.24f, 0f, 0.4f); seg(st, -0.16f, 0.4f, 0.16f, 0.4f)
            }
            Glyph.SEND -> fl.apply { moveTo(-0.38f, -0.36f); lineTo(0.42f, 0f); lineTo(-0.38f, 0.36f); lineTo(-0.24f, 0f); close() }
            Glyph.GEAR -> {
                st.addCircle(0f, 0f, 0.22f, Path.Direction.CW)
                for (k in 0 until 8) { val a = Math.toRadians(k * 45.0); seg(st, 0.29f * cos(a).toFloat(), 0.29f * sin(a).toFloat(), 0.41f * cos(a).toFloat(), 0.41f * sin(a).toFloat()) }
                fl.addCircle(0f, 0f, 0.075f, Path.Direction.CW)
            }
            Glyph.PLUS -> { seg(st, -0.32f, 0f, 0.32f, 0f); seg(st, 0f, -0.32f, 0f, 0.32f) }
            Glyph.CAMERA -> {
                st.addRoundRect(RectF(-0.42f, -0.2f, 0.42f, 0.3f), 0.06f, 0.06f, Path.Direction.CW)
                st.moveTo(-0.16f, -0.2f); st.lineTo(-0.1f, -0.32f); st.lineTo(0.1f, -0.32f); st.lineTo(0.16f, -0.2f)
                st.addCircle(0f, 0.05f, 0.14f, Path.Direction.CW)
                fl.addCircle(0.29f, -0.09f, 0.035f, Path.Direction.CW)
            }
            Glyph.TARGET -> {
                st.addCircle(0f, 0f, 0.29f, Path.Direction.CW)
                seg(st, 0f, -0.46f, 0f, -0.17f); seg(st, 0f, 0.17f, 0f, 0.46f); seg(st, -0.46f, 0f, -0.17f, 0f); seg(st, 0.17f, 0f, 0.46f, 0f)
                fl.addCircle(0f, 0f, 0.06f, Path.Direction.CW)
            }
            Glyph.LIST -> for (y in listOf(-0.26f, 0f, 0.26f)) { fl.addRect(-0.42f, y - 0.05f, -0.32f, y + 0.05f, Path.Direction.CW); seg(st, -0.18f, y, 0.42f, y) }
            Glyph.READ -> { // a page of text
                st.moveTo(0.16f, -0.42f); st.lineTo(-0.32f, -0.42f); st.lineTo(-0.32f, 0.42f); st.lineTo(0.32f, 0.42f); st.lineTo(0.32f, -0.26f); st.close()
                seg(st, -0.16f, -0.14f, 0.16f, -0.14f); seg(st, -0.16f, 0.04f, 0.16f, 0.04f); seg(st, -0.16f, 0.22f, 0.06f, 0.22f)
            }
            Glyph.TEACH -> {
                st.moveTo(0f, -0.2f); st.lineTo(-0.42f, -0.3f); st.lineTo(-0.42f, 0.26f); st.lineTo(0f, 0.34f); st.close()
                st.moveTo(0f, -0.2f); st.lineTo(0.42f, -0.3f); st.lineTo(0.42f, 0.26f); st.lineTo(0f, 0.34f)
                seg(st, -0.3f, -0.1f, -0.12f, -0.06f); seg(st, -0.3f, 0.06f, -0.12f, 0.1f)
            }
            Glyph.LIVE -> listOf(-0.36f to 0.1f, -0.18f to 0.22f, 0f to 0.34f, 0.18f to 0.22f, 0.36f to 0.1f).forEach { (x, h) -> seg(st, x, -h, x, h) }
            Glyph.STOP -> fl.addRoundRect(RectF(-0.27f, -0.27f, 0.27f, 0.27f), 0.05f, 0.05f, Path.Direction.CW)
            Glyph.CHECK -> { st.moveTo(-0.34f, 0.02f); st.lineTo(-0.1f, 0.26f); st.lineTo(0.36f, -0.26f) }
            Glyph.CROSS -> { seg(st, -0.27f, -0.27f, 0.27f, 0.27f); seg(st, 0.27f, -0.27f, -0.27f, 0.27f) }
            Glyph.WARN -> {
                st.moveTo(0f, -0.4f); st.lineTo(0.44f, 0.36f); st.lineTo(-0.44f, 0.36f); st.close()
                seg(st, 0f, -0.1f, 0f, 0.12f); fl.addCircle(0f, 0.24f, 0.045f, Path.Direction.CW)
            }
            Glyph.BOLT -> fl.apply { moveTo(0.1f, -0.46f); lineTo(-0.3f, 0.06f); lineTo(-0.03f, 0.06f); lineTo(-0.1f, 0.46f); lineTo(0.3f, -0.08f); lineTo(0.03f, -0.08f); close() }
            Glyph.SPIN -> { st.addArc(RectF(-0.32f, -0.32f, 0.32f, 0.32f), -60f, 280f); arrowHead(fl, 0.32f, 220f) }
            Glyph.POINT -> {
                seg(st, -0.3f, 0.3f, 0.3f, -0.3f); seg(st, 0.3f, -0.3f, 0.02f, -0.3f); seg(st, 0.3f, -0.3f, 0.3f, -0.02f)
                seg(st, -0.42f, 0.14f, -0.42f, 0.42f); seg(st, -0.42f, 0.42f, -0.14f, 0.42f)
            }
            Glyph.BACK -> { st.moveTo(0.14f, -0.32f); st.lineTo(-0.18f, 0f); st.lineTo(0.14f, 0.32f) }
            Glyph.NEXT -> { st.moveTo(-0.14f, -0.32f); st.lineTo(0.18f, 0f); st.lineTo(-0.14f, 0.32f) }
            Glyph.PLAY -> fl.apply { moveTo(-0.22f, -0.33f); lineTo(0.34f, 0f); lineTo(-0.22f, 0.33f); close() }
            Glyph.PAUSE -> { fl.addRect(-0.26f, -0.3f, -0.08f, 0.3f, Path.Direction.CW); fl.addRect(0.08f, -0.3f, 0.26f, 0.3f, Path.Direction.CW) }
            Glyph.SOUND, Glyph.MUTE -> {
                fl.moveTo(-0.44f, -0.12f); fl.lineTo(-0.26f, -0.12f); fl.lineTo(-0.04f, -0.32f); fl.lineTo(-0.04f, 0.32f); fl.lineTo(-0.26f, 0.12f); fl.lineTo(-0.44f, 0.12f); fl.close()
                if (g == Glyph.SOUND) {
                    st.addArc(RectF(-0.22f, -0.2f, 0.18f, 0.2f), -50f, 100f)
                    st.addArc(RectF(-0.4f, -0.38f, 0.36f, 0.38f), -50f, 100f)
                } else { seg(st, 0.12f, -0.14f, 0.4f, 0.14f); seg(st, 0.4f, -0.14f, 0.12f, 0.14f) }
            }
            Glyph.POWER -> { st.addArc(RectF(-0.32f, -0.3f, 0.32f, 0.34f), -55f, 290f); seg(st, 0f, -0.44f, 0f, -0.06f) }
            Glyph.DOT -> fl.addCircle(0f, 0f, 0.17f, Path.Direction.CW)
            Glyph.RING -> st.addCircle(0f, 0f, 0.17f, Path.Direction.CW)
            Glyph.BLOCK -> { st.addCircle(0f, 0f, 0.36f, Path.Direction.CW); seg(st, -0.25f, 0.25f, 0.25f, -0.25f) }
            Glyph.KEY -> {
                st.addCircle(-0.22f, 0f, 0.16f, Path.Direction.CW)
                seg(st, -0.06f, 0f, 0.42f, 0f); seg(st, 0.26f, 0f, 0.26f, 0.15f); seg(st, 0.38f, 0f, 0.38f, 0.12f)
            }
            Glyph.BELL -> {
                st.moveTo(-0.26f, 0.2f); st.cubicTo(-0.2f, 0.08f, -0.26f, -0.32f, 0f, -0.33f); st.cubicTo(0.26f, -0.32f, 0.2f, 0.08f, 0.26f, 0.2f)
                seg(st, -0.36f, 0.2f, 0.36f, 0.2f); fl.addCircle(0f, 0.32f, 0.065f, Path.Direction.CW)
            }
            Glyph.BATTERY -> {
                st.addRoundRect(RectF(-0.42f, -0.18f, 0.3f, 0.18f), 0.04f, 0.04f, Path.Direction.CW)
                fl.addRect(0.33f, -0.08f, 0.42f, 0.08f, Path.Direction.CW); fl.addRect(-0.33f, -0.09f, 0.06f, 0.09f, Path.Direction.CW)
            }
            Glyph.PERSON -> { st.addCircle(0f, -0.17f, 0.15f, Path.Direction.CW); st.addArc(RectF(-0.34f, 0.08f, 0.34f, 0.72f), 180f, 180f) }
            Glyph.LOAD -> { // down into the phone
                seg(st, 0f, -0.42f, 0f, 0.14f); st.moveTo(-0.2f, -0.06f); st.lineTo(0f, 0.14f); st.lineTo(0.2f, -0.06f)
                st.moveTo(-0.38f, 0.16f); st.lineTo(-0.38f, 0.4f); st.lineTo(0.38f, 0.4f); st.lineTo(0.38f, 0.16f)
            }
            Glyph.BUBBLE -> { // a round speech balloon
                st.addArc(RectF(-0.38f, -0.4f, 0.38f, 0.32f), 118f, 324f)
                st.moveTo(-0.18f, 0.28f); st.lineTo(-0.24f, 0.44f); st.lineTo(0.03f, 0.32f)
                for (x in listOf(-0.17f, 0f, 0.17f)) fl.addCircle(x, -0.04f, 0.045f, Path.Direction.CW)
            }
            Glyph.WIDEN -> for (k in listOf(-1f, 1f)) { // to the whole screen
                seg(st, 0.1f * k, 0.1f * k, 0.34f * k, 0.34f * k)
                st.moveTo(0.34f * k, 0.08f * k); st.lineTo(0.34f * k, 0.34f * k); st.lineTo(0.08f * k, 0.34f * k)
            }
            Glyph.HISTORY -> { // a clock that turns back
                st.addArc(RectF(-0.36f, -0.36f, 0.36f, 0.36f), -150f, 300f)
                seg(st, -0.4f, -0.4f, -0.37f, -0.15f); seg(st, -0.37f, -0.15f, -0.13f, -0.19f)
                seg(st, 0f, -0.18f, 0f, 0.02f); seg(st, 0f, 0.02f, 0.14f, 0.1f)
            }
            Glyph.SHARE -> {
                seg(st, -0.17f, -0.06f, 0.17f, -0.23f); seg(st, -0.17f, 0.06f, 0.17f, 0.23f)
                st.addCircle(-0.27f, 0f, 0.11f, Path.Direction.CW); st.addCircle(0.27f, -0.28f, 0.11f, Path.Direction.CW); st.addCircle(0.27f, 0.28f, 0.11f, Path.Direction.CW)
            }
            Glyph.MEMORY -> { // a chip with its pins
                st.addRoundRect(RectF(-0.27f, -0.27f, 0.27f, 0.27f), 0.06f, 0.06f, Path.Direction.CW)
                for (k in listOf(-0.14f, 0.14f)) for (e in listOf(-1f, 1f)) { seg(st, k, 0.27f * e, k, 0.42f * e); seg(st, 0.27f * e, k, 0.42f * e, k) }
                fl.addCircle(0f, 0f, 0.09f, Path.Direction.CW)
            }
            Glyph.SHRINK -> seg(st, -0.3f, 0.2f, 0.3f, 0.2f)
            Glyph.SHIELD -> {
                st.moveTo(0f, -0.42f); st.lineTo(0.34f, -0.28f); st.lineTo(0.3f, 0.06f)
                st.cubicTo(0.26f, 0.26f, 0.12f, 0.36f, 0f, 0.44f); st.cubicTo(-0.12f, 0.36f, -0.26f, 0.26f, -0.3f, 0.06f); st.lineTo(-0.34f, -0.28f); st.close()
                seg(st, 0f, -0.24f, 0f, 0.26f)
            }
        }
    }

    private fun seg(p: Path, x1: Float, y1: Float, x2: Float, y2: Float) { p.moveTo(x1, y1); p.lineTo(x2, y2) }

    /** A small filled arrowhead at [deg] on a circle of radius [r], pointing along a clockwise turn. */
    private fun arrowHead(p: Path, r: Float, deg: Float) {
        val a = Math.toRadians(deg.toDouble())
        val px = r * cos(a).toFloat(); val py = r * sin(a).toFloat()
        val tx = -sin(a).toFloat(); val ty = cos(a).toFloat()
        val nx = cos(a).toFloat(); val ny = sin(a).toFloat()
        p.moveTo(px + tx * 0.16f, py + ty * 0.16f)
        p.lineTo(px + nx * 0.11f, py + ny * 0.11f)
        p.lineTo(px - nx * 0.11f, py - ny * 0.11f)
        p.close()
    }

    /** The colour a glyph takes inside text: warnings amber, refusals red, the rest as the text. */
    fun tone(g: Glyph, text: Int): Int = when (g) {
        Glyph.WARN, Glyph.BOLT -> Hud.AMBER
        Glyph.CROSS, Glyph.BLOCK -> Hud.RED
        else -> text
    }
}

/** A [Glyph] as a Drawable, for buttons, text and image views; its colour is read when drawn. */
class GlyphDrawable(var glyph: Glyph, private val size: Int, private val color: () -> Int) : Drawable() {
    private var alphaNow = 255

    override fun draw(canvas: Canvas) {
        val b = bounds
        val c = color()
        Glyphs.draw(canvas, glyph, b.exactCenterX(), b.exactCenterY(), min(b.width(), b.height()).toFloat(),
            Color.argb(Color.alpha(c) * alphaNow / 255, Color.red(c), Color.green(c), Color.blue(c)))
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { alphaNow = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

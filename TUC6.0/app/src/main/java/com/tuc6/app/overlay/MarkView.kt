package com.tuc6.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.overlay.ArrowLayout
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws TUC's marks: bigarrow's big arrow with a sign, Nus' ring / frame / underline / red pen.
 * Click-through by construction (the window it lives in is not touchable). Marks fade in, the
 * target pulses, and everything removes itself after [lifetimeMs]: no mark outlives its answer.
 */
class MarkView(context: Context) : View(context) {
    /** Maps frame pixels (what the model saw) to this view's pixels. */
    data class Mapping(val scale: Float, val dx: Float, val dy: Float) {
        fun rect(r: Rect) = Rect(r.x * scale + dx, r.y * scale + dy, r.w * scale, r.h * scale)
        companion object { val IDENTITY = Mapping(1f, 0f, 0f) }
    }

    var lifetimeMs = 12_000L
    private var marks: List<PlacedMark> = emptyList()
    private var mapping = Mapping.IDENTITY
    private var progress = 1f
    private var pulse = 0f
    private val d = resources.displayMetrics.density
    private val unit = 3f * d

    private val orange = Color.rgb(255, 106, 0)
    private val pen = Color.rgb(224, 30, 40)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17f * d; isFakeBoldText = true }
    private val dash = DashPathEffect(floatArrayOf(10f * d, 7f * d), 0f)

    private val drawIn = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 520; interpolator = DecelerateInterpolator()
        addUpdateListener { progress = it.animatedValue as Float; invalidate() }
    }
    private val pulser = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
        duration = 1400; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
    }
    private val clearer = Runnable { clear() }

    fun show(newMarks: List<PlacedMark>, map: Mapping = Mapping.IDENTITY) {
        marks = newMarks
        mapping = map
        removeCallbacks(clearer)
        if (marks.isEmpty()) { clear(); return }
        drawIn.start()
        if (!pulser.isStarted) pulser.start()
        postDelayed(clearer, lifetimeMs)
    }

    /** Move existing marks (camera tracking) without replaying the draw-in. */
    fun update(newMarks: List<PlacedMark>, map: Mapping) { marks = newMarks; mapping = map; invalidate() }

    fun clear() {
        marks = emptyList(); pulser.cancel(); removeCallbacks(clearer); invalidate()
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); drawIn.cancel(); pulser.cancel() }

    override fun onDraw(canvas: Canvas) {
        if (marks.isEmpty()) return
        val screen = Rect(0f, 0f, width.toFloat(), height.toFloat())
        val placed = mutableListOf<Rect>()
        for (m in marks) {
            val r = mapping.rect(m.rect)
            val approx = m.certainty == Certainty.APPROXIMATE
            when (m.shape) {
                MarkShape.ARROW -> arrow(canvas, r, m.label, screen, placed, approx)
                MarkShape.CIRCLE -> ring(canvas, r, orange, approx)
                MarkShape.BOX -> frame(canvas, r, approx)
                MarkShape.UNDERLINE -> underline(canvas, r)
                MarkShape.LINK -> m.to?.let { link(canvas, r, mapping.rect(it), screen) }
                MarkShape.WRONG -> { ring(canvas, r, pen, approx); if (m.note.isNotBlank()) note(canvas, r, m.note) }
                MarkShape.RIGHT -> tick(canvas, r)
            }
            placed += r
        }
    }

    private fun outlined(canvas: Canvas, path: Path, color: Int, width: Float, approx: Boolean) {
        val a = (255 * progress * if (approx) 0.75f else 1f).toInt()
        stroke.pathEffect = if (approx) dash else null
        stroke.color = Color.WHITE; stroke.alpha = a; stroke.strokeWidth = width + 3f * d
        canvas.drawPath(path, stroke)
        stroke.color = color; stroke.alpha = a; stroke.strokeWidth = width
        canvas.drawPath(path, stroke)
        stroke.pathEffect = null
    }

    private fun ring(canvas: Canvas, r: Rect, color: Int, approx: Boolean) {
        val grow = (if (approx) 10f else 6f) * d + 2f * d * sin(pulse)
        val oval = RectF(r.x - grow, r.y - grow, r.right + grow, r.bottom + grow)
        val path = Path().apply { addArc(oval, -100f, 380f * progress) }
        outlined(canvas, path, color, 4f * d, approx)
    }

    private fun frame(canvas: Canvas, r: Rect, approx: Boolean) {
        val g = 5f * d
        val path = Path().apply { addRoundRect(RectF(r.x - g, r.y - g, r.right + g, r.bottom + g), 10f * d, 10f * d, Path.Direction.CW) }
        outlined(canvas, path, orange, 4f * d, approx)
    }

    private fun underline(canvas: Canvas, r: Rect) {
        val y = r.bottom + 4f * d
        val path = Path().apply { moveTo(r.x, y); lineTo(r.x + r.w * progress, y - 1.5f * d) }
        outlined(canvas, path, orange, 4f * d, false)
    }

    private fun tick(canvas: Canvas, r: Rect) {
        val x = r.right + 8f * d; val y = r.center.y
        val path = Path().apply { moveTo(x, y); lineTo(x + 8f * d, y + 9f * d); lineTo(x + 24f * d, y - 14f * d) }
        outlined(canvas, path, pen, 4f * d, false)
    }

    private fun note(canvas: Canvas, r: Rect, s: String) {
        text.color = pen
        val x = min(r.right + 10f * d, width - text.measureText(s) - 8f * d)
        canvas.drawText(s, max(4f * d, x), r.y - 8f * d, text)
        text.color = Color.WHITE
    }

    /** bigarrow's arrow: sign placed where it fits, shaft bowed away from the edges, head at the target. */
    private fun arrow(canvas: Canvas, r: Rect, label: String, screen: Rect, others: List<Rect>, approx: Boolean) {
        ring(canvas, r, orange, approx)
        val lines = wrap(label.ifBlank { "Here" }.let { if (approx) "$it (about here)" else it }, min(width * 0.6f, 300f * d))
        val signW = lines.maxOf { text.measureText(it) } + 28f * d
        val signH = lines.size * (text.textSize * 1.25f) + 20f * d
        val a = ArrowLayout.layout(r, signW, signH, screen, others, unit)
        val shaft = Path()
        val steps = 24
        val end = (steps * progress).toInt().coerceAtLeast(1)
        for (i in 0..end) {
            val p = ArrowLayout.quad(a.tail, a.control, a.shaftEnd, i / steps.toFloat())
            if (i == 0) shaft.moveTo(p.x, p.y) else shaft.lineTo(p.x, p.y)
        }
        outlined(canvas, shaft, orange, 7f * d, approx)
        if (progress > 0.85f) {
            val head = Path().apply { moveTo(a.tip.x, a.tip.y); lineTo(a.headLeft.x, a.headLeft.y); lineTo(a.headRight.x, a.headRight.y); close() }
            stroke.color = Color.WHITE; stroke.strokeWidth = 3f * d; canvas.drawPath(head, stroke)
            fill.color = orange; fill.alpha = 255; canvas.drawPath(head, fill)
        }
        sign(canvas, a.sign, lines)
    }

    private fun link(canvas: Canvas, from: Rect, to: Rect, screen: Rect) {
        val tail = ArrowLayout.edgePoint(from.inset(-6f * d), to.center)
        val tip = ArrowLayout.edgePoint(to.inset(-6f * d), from.center)
        val c = ArrowLayout.controlPoint(tail, tip, (tip - tail).normalized.perpendicular, screen)
        val path = Path().apply { moveTo(tail.x, tail.y); quadTo(c.x, c.y, tip.x, tip.y) }
        outlined(canvas, path, orange, 4f * d, false)
        val dir = (tip - c).normalized
        val base = tip - dir * (14f * d); val side = dir.perpendicular * (7f * d)
        val head = Path().apply { moveTo(tip.x, tip.y); lineTo(base.x + side.x, base.y + side.y); lineTo(base.x - side.x, base.y - side.y); close() }
        fill.color = orange; canvas.drawPath(head, fill)
    }

    private fun sign(canvas: Canvas, s: Rect, lines: List<String>) {
        val box = RectF(s.x, s.y, s.right, s.bottom)
        fill.color = Color.argb((235 * progress).toInt(), 27, 29, 42)
        canvas.drawRoundRect(box, 14f * d, 14f * d, fill)
        stroke.color = orange; stroke.alpha = (255 * progress).toInt(); stroke.strokeWidth = 3f * d
        canvas.drawRoundRect(box, 14f * d, 14f * d, stroke)
        text.alpha = (255 * progress).toInt()
        var y = s.y + 10f * d + text.textSize
        for (l in lines) { canvas.drawText(l, s.x + 14f * d, y, text); y += text.textSize * 1.25f }
    }

    /** At most three lines that fit [maxW]. */
    private fun wrap(s: String, maxW: Float): List<String> {
        val out = mutableListOf<String>()
        var rest = s.trim()
        while (rest.isNotEmpty() && out.size < 3) {
            var n = text.breakText(rest, true, maxW, null)
            if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > 0 }?.let { n = it }
            out += rest.substring(0, n).trim()
            rest = rest.substring(n).trim()
        }
        if (rest.isNotEmpty()) out[out.lastIndex] = out.last().dropLast(1) + "…"
        return out
    }

}

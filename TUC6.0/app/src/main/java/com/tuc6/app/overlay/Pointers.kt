package com.tuc6.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import com.tuc6.core.model.Rect
import com.tuc6.core.overlay.ArrowLayout
import com.tuc6.core.web.Spot
import kotlin.math.max
import kotlin.math.min

/**
 * The teaching drawn on a picture: the rest of it a little darker, brackets around each thing, and a
 * big glowing arrow to it from a sign that says what it is. Where there is no room for a sign, a
 * number stands in for it, and the words are under the picture.
 */
class Pointers(ctx: Context) {
    private val d = ctx.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dim = Paint().apply { color = Color.argb(92, 2, 8, 16) }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.SANS; color = Hud.TEXT }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.MONO; color = Color.rgb(3, 9, 18); textAlign = Paint.Align.CENTER }

    /** [pic]: where the whole picture lies; [room]: where signs may be. [t]: 0 to 1 while the arrows arrive. */
    fun draw(c: Canvas, pic: RectF, room: RectF, spots: List<Spot>, t: Float = 1f, big: Boolean = false) {
        val placed = spots.withIndex().filter { it.value.placed }
        if (placed.isEmpty() || t <= 0f) return
        body.textSize = (if (big) 15f else 12.5f) * d
        val screen = Rect(room.left, room.top, room.width(), room.height())
        val things = placed.map { (_, s) ->
            val r = Rect(pic.left + s.x * pic.width(), pic.top + s.y * pic.height(), s.w * pic.width(), s.h * pic.height())
            val least = 12f * d
            Rect(r.center.x - max(r.w, least) / 2, r.center.y - max(r.h, least) / 2, max(r.w, least), max(r.h, least))
        }
        c.save()
        for (r in things) c.clipOutRect(r.x - 4 * d, r.y - 4 * d, r.right + 4 * d, r.bottom + 4 * d)
        dim.alpha = (92 * min(1f, t * 2)).toInt()
        c.drawRect(max(pic.left, room.left), max(pic.top, room.top), min(pic.right, room.right), min(pic.bottom, room.bottom), dim)
        c.restore()
        for (r in things) brackets(c, r, t)
        val taken = mutableListOf<Rect>()
        placed.forEachIndexed { k, (i, s) ->
            // Of something that fills the picture, its middle is pointed at.
            val r = things[k].let { if (it.w * it.h > 0.4f * pic.width() * pic.height()) Rect(it.center.x - it.w * 0.12f, it.center.y - it.h * 0.12f, it.w * 0.24f, it.h * 0.24f) else it }
            val others = things.filterIndexed { j, o -> j != k && !o.contains(r) } + taken
            val lines = wrap(s.words, min(screen.w * 0.52f, (if (big) 240f else 170f) * d))
            val badge = 20f * d
            val signW = lines.maxOf { body.measureText(it) } + 22f * d + if (placed.size > 1) badge + 6f * d else 0f
            val signH = lines.size * body.textSize * 1.25f + 14f * d
            var a = ArrowLayout.layout(r, signW, signH, screen, others, UNIT * d)
            val covered = (others + r).sumOf { ((it.intersect(a.sign)?.area ?: 0f)).toDouble() } / a.sign.area
            val sign = placed.size == 1 || covered < 0.06 && screen.contains(a.sign)
            if (!sign) a = ArrowLayout.layout(r, badge, badge, screen, others, UNIT * d)
            arrow(c, a, t)
            taken += a.sign
            val show = ((t - 0.6f) / 0.3f).coerceIn(0f, 1f)
            if (show > 0f) if (sign) sign(c, a.sign, lines, if (placed.size > 1) i + 1 else 0, badge, show) else badge(c, a.sign.center.x, a.sign.center.y, badge / 2, i + 1, show)
        }
    }

    private fun stroke(width: Float, color: Int, glow: Float = 0f) { line.strokeWidth = width; line.color = color; if (glow > 0) line.setShadowLayer(glow, 0f, 0f, color) else line.clearShadowLayer() }

    private fun brackets(c: Canvas, r: Rect, t: Float) {
        val out = 4f * d + 22f * d * (1f - min(1f, t / 0.4f))
        val b = RectF(r.x - out, r.y - out, r.right + out, r.bottom + out)
        val len = (min(r.w, r.h) * 0.35f).coerceIn(7f * d, 20f * d)
        val p = Path().apply {
            moveTo(b.left, b.top + len); lineTo(b.left, b.top); lineTo(b.left + len, b.top)
            moveTo(b.right - len, b.top); lineTo(b.right, b.top); lineTo(b.right, b.top + len)
            moveTo(b.right, b.bottom - len); lineTo(b.right, b.bottom); lineTo(b.right - len, b.bottom)
            moveTo(b.left + len, b.bottom); lineTo(b.left, b.bottom); lineTo(b.left, b.bottom - len)
        }
        // Dark under it, so that it is seen on a white page as well as on a dark one.
        stroke(5f * d, HALO); c.drawPath(p, line)
        stroke(2.4f * d, Hud.CYAN, 6f * d); c.drawPath(p, line)
    }

    private fun arrow(c: Canvas, a: ArrowLayout.Arrow, t: Float) {
        val grown = ((t - 0.3f) / 0.4f).coerceIn(0f, 1f)
        if (grown <= 0f) return
        val shaft = Path().apply { moveTo(a.tail.x, a.tail.y); quadTo(a.control.x, a.control.y, a.shaftEnd.x, a.shaftEnd.y) }
        val m = PathMeasure(shaft, false)
        val part = Path().also { m.getSegment(0f, m.length * grown, it, true) }
        val head = Path().apply { moveTo(a.tip.x, a.tip.y); lineTo(a.headLeft.x, a.headLeft.y); lineTo(a.headRight.x, a.headRight.y); close() }
        stroke(7.5f * d, HALO); c.drawPath(part, line)
        if (grown >= 1f) { stroke(4f * d, HALO); c.drawPath(head, line) }
        stroke(4f * d, Hud.AMBER, 8f * d); c.drawPath(part, line)
        if (grown >= 1f) { fill.shader = null; fill.style = Paint.Style.FILL; fill.color = Hud.AMBER; fill.setShadowLayer(8f * d, 0f, 0f, Hud.AMBER); c.drawPath(head, fill); fill.clearShadowLayer() }
    }

    private fun sign(c: Canvas, s: Rect, lines: List<String>, n: Int, badge: Float, show: Float) {
        val path = Hud.chamfer(RectF(s.x, s.y, s.right, s.bottom), 7f * d)
        fill.style = Paint.Style.FILL; fill.color = Color.argb((240 * show).toInt(), 4, 14, 26); c.drawPath(path, fill)
        stroke(1.6f * d, Hud.AMBER, 5f * d); line.alpha = (255 * show).toInt(); c.drawPath(path, line)
        var x = s.x + 11f * d
        if (n > 0) { badge(c, x + badge / 2 - 2 * d, s.center.y, badge / 2, n, show); x += badge + 6f * d }
        body.alpha = (255 * show).toInt()
        var y = s.y + 7f * d + body.textSize * 0.98f
        for (l in lines) { c.drawText(l, x, y, body); y += body.textSize * 1.25f }
    }

    private fun badge(c: Canvas, x: Float, y: Float, r: Float, n: Int, show: Float) {
        fill.style = Paint.Style.FILL; fill.color = HALO; c.drawCircle(x, y, r + 1.5f * d, fill)
        fill.color = Hud.AMBER; fill.alpha = (255 * show).toInt(); c.drawCircle(x, y, r, fill)
        number.textSize = r * 1.25f
        c.drawText("$n", x, y + number.textSize * 0.36f, number)
    }

    private fun wrap(s: String, most: Float): List<String> {
        val out = mutableListOf<String>()
        var line = ""
        for (w in s.trim().split(Regex("\\s+"))) {
            val next = if (line.isEmpty()) w else "$line $w"
            if (line.isNotEmpty() && body.measureText(next) > most) { out += line; line = w } else line = next
        }
        out += line
        return if (out.size <= 3) out else out.take(2) + (out[2] + "…")
    }

    private companion object {
        const val UNIT = 2.6f
        val HALO = Color.argb(170, 2, 8, 16)
    }
}

package com.tuc6.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.tuc6.core.talk.Window
import kotlin.math.ceil

/** How much of what Jarvis can keep in mind word for word this conversation takes: slanted cells that fill up. */
class ContextGauge(ctx: Context, private val cells: Int = 12, height: Float = 8f) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val tall = height * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cell = Path()

    var fill = Window.Fill(0f, 0, 0)
        set(v) { if (field != v) { field = v; contentDescription = "Context ${percent(v)} full"; invalidate() } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize((cells * 8 * d).toInt(), w), resolveSize((tall + 2 * d).toInt(), h))

    override fun onDraw(c: Canvas) {
        val lean = tall * 0.45f
        val each = (width - lean) / cells
        val lit = if (fill.whole + fill.noted == 0) 0 else ceil(fill.part * cells).toInt().coerceIn(1, cells)
        val top = (height - tall) / 2
        for (i in 0 until cells) {
            val x = i * each; val w = each - 2.5f * d
            cell.reset(); cell.moveTo(x + lean, top); cell.lineTo(x + lean + w, top); cell.lineTo(x + w, top + tall); cell.lineTo(x, top + tall); cell.close()
            paint.color = if (i >= lit) Hud.CYAN_FAINT else if (i >= cells * 5 / 6) Hud.AMBER else Hud.CYAN
            c.drawPath(cell, paint)
        }
    }

    companion object { fun percent(f: Window.Fill) = "${(f.part * 100).toInt().coerceAtLeast(if (f.whole + f.noted > 0) 1 else 0)}%" }
}

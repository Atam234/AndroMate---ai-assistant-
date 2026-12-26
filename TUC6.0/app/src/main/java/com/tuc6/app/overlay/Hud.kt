package com.tuc6.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.widget.TextView

/**
 * TUC's holographic HUD look: cyan light on dark glass, chamfered panels, thin glowing lines and
 * monospace readouts. One place for every colour and shape so the overlay, the bubble, the chat
 * and the app screens all match.
 */
object Hud {
    val CYAN = Color.rgb(0, 229, 255)
    val CYAN_SOFT = Color.argb(150, 0, 229, 255)
    val CYAN_FAINT = Color.argb(45, 0, 229, 255)
    val AMBER = Color.rgb(255, 179, 0)
    val RED = Color.rgb(255, 64, 80)
    val GLASS = Color.argb(246, 8, 20, 34)
    val GLASS_DEEP = Color.argb(250, 3, 9, 18)
    val TEXT = Color.rgb(220, 248, 255)
    val TEXT_DIM = Color.rgb(120, 170, 185)
    val MONO: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    val SANS: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)

    /** A rectangle with its top-left and bottom-right corners cut off: the HUD panel outline. */
    fun chamfer(r: RectF, cut: Float): Path = Path().apply {
        moveTo(r.left + cut, r.top)
        lineTo(r.right, r.top)
        lineTo(r.right, r.bottom - cut)
        lineTo(r.right - cut, r.bottom)
        lineTo(r.left, r.bottom)
        lineTo(r.left, r.top + cut)
        close()
    }

    /** Glass panel with a glowing chamfered border and faint scan lines, for any View background. */
    class PanelDrawable(private val ctx: Context, private val accent: Int = CYAN, private val deep: Boolean = false, private val opaque: Boolean = false) : Drawable() {
        private val cut = dp(ctx, 12f)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(ctx, 1.4f); color = accent
            setShadowLayer(dp(ctx, 6f), 0f, 0f, accent)
        }
        private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(ctx, 3f); color = accent }
        private val scan = Paint().apply { color = Color.argb(14, 0, 229, 255) }

        override fun draw(canvas: Canvas) {
            val b = RectF(bounds).apply { inset(dp(ctx, 2f), dp(ctx, 2f)) }
            val path = chamfer(b, cut)
            fill.shader = LinearGradient(0f, b.top, 0f, b.bottom, if (deep) GLASS_DEEP else GLASS, GLASS_DEEP, Shader.TileMode.CLAMP)
            if (opaque) { fill.shader = null; fill.color = Color.rgb(3, 9, 18); canvas.drawPath(path, fill) } // much text on it: nothing shines through
            else canvas.drawPath(path, fill)
            canvas.save(); canvas.clipPath(path)
            var y = b.top; val step = dp(ctx, 4f)
            while (y < b.bottom) { canvas.drawRect(b.left, y, b.right, y + 1f, scan); y += step }
            canvas.restore()
            canvas.drawPath(path, edge)
            // Bright ticks on the two whole corners, the way HUD frames mark their extent.
            val t = dp(ctx, 14f)
            canvas.drawLine(b.right - t, b.top, b.right, b.top, tick); canvas.drawLine(b.right, b.top, b.right, b.top + t, tick)
            canvas.drawLine(b.left, b.bottom - t, b.left, b.bottom, tick); canvas.drawLine(b.left, b.bottom, b.left + t, b.bottom, tick)
        }

        override fun setAlpha(alpha: Int) { fill.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { fill.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    fun label(tv: TextView, mono: Boolean = false, sizeSp: Float = 14f, color: Int = TEXT): TextView = tv.apply {
        typeface = if (mono) MONO else SANS
        textSize = sizeSp
        setTextColor(color)
        if (mono) letterSpacing = 0.08f
        setShadowLayer(dp(context, 4f), 0f, 0f, CYAN_SOFT)
    }
}

package com.tuc6.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import com.tuc6.core.overlay.ArrowLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * TUC's marks as a holographic HUD: a scan sweeps the screen, a reticle locks onto each target
 * (shrinking rings, rotating arcs, corner brackets), and a glowing leader line with flowing light
 * runs to a glass panel that names it. Placement still comes from bigarrow's layout, so panels sit
 * where they fit. Click-through (its window is not touchable). Marks stay until they are cleared,
 * at most [lifetimeMs]; [hidden] puts them away while what they point at is out of sight. After the
 * first seconds they calm down: the dimming lifts and they are redrawn less often.
 */
class MarkView(context: Context) : View(context) {
    /** Maps frame pixels (what the model saw) to this view's pixels. */
    data class Mapping(val scale: Float, val dx: Float, val dy: Float) {
        fun rect(r: Rect) = Rect(r.x * scale + dx, r.y * scale + dy, r.w * scale, r.h * scale)
        companion object { val IDENTITY = Mapping(1f, 0f, 0f) }
    }

    /** Whether a thing can be seen now. In the camera view things go out of the picture and come back. */
    enum class Sight {
        SEEN,
        /** Outside the picture: an arrow at the edge shows which way to turn. */
        AWAY,
        /** Not recognised just now: nothing is drawn, rather than an arrow on something else. */
        LOST,
    }

    var lifetimeMs = 12_000L
    private var marks: List<PlacedMark> = emptyList()
    private var mapping = Mapping.IDENTITY
    private var shownAt = 0L
    private var now = 0L
    private val d = resources.displayMetrics.density

    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.MITER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.MONO; textSize = 10f * d; letterSpacing = 0.12f }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.SANS; textSize = 15f * d; color = Hud.TEXT }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Hud.SANS; textSize = 12f * d; color = Hud.TEXT }
    private val sweep = Paint()

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener {
            val at = System.currentTimeMillis()
            if (hidden || (calm && at - now < CALM_FRAME_MS)) return@addUpdateListener
            now = at; invalidate()
        }
    }
    private val clearer = Runnable { clear() }
    private val calm: Boolean get() = marks.isNotEmpty() && tapped < 0 && System.currentTimeMillis() - shownAt > CALM_AFTER_MS

    /** For each of [marks]; empty: all of them can be seen. */
    private var sights: List<Sight> = emptyList()
    private fun sight(i: Int) = sights.getOrNull(i) ?: Sight.SEEN
    /** The marks that are drawn, and the number each has among all. */
    private var drawn: List<PlacedMark> = emptyList()
    private var numbers: List<Int> = emptyList()
    /** The part of the view no panel covers, for names and edge arrows (null: all of it). */
    var free: Rect? = null

    /** The marks are kept but not drawn: what they point at is not on the screen just now. */
    var hidden = false
        set(v) {
            if (field == v) return
            field = v
            if (!v) { shownAt = System.currentTimeMillis(); now = shownAt } // back again: it locks on anew
            invalidate(); tell()
        }
    /** Told whether ordinary marks can be seen now. */
    var onVisible: ((Boolean) -> Unit)? = null
    private var toldVisible = false
    private fun tell() {
        val v = marks.isNotEmpty() && !hidden && tourFocus < 0
        if (v != toldVisible) { toldVisible = v; onVisible?.invoke(v) }
    }

    fun show(newMarks: List<PlacedMark>, map: Mapping = Mapping.IDENTITY) {
        scanRects = emptyList()
        page = null
        hidden = false
        tapped = -1
        marks = newMarks
        mapping = map
        tourFocus = -1
        removeCallbacks(clearer)
        if (marks.isEmpty()) { clear(); return }
        shownAt = System.currentTimeMillis(); now = shownAt
        if (!ticker.isStarted) ticker.start()
        postDelayed(clearer, lifetimeMs)
        tell()
    }

    // ---- reading aloud ---------------------------------------------------------------------------------

    private var page: Rect? = null

    /** The paragraph being read, framed ([r] null: not on the screen now). */
    fun showReading(r: Rect?, map: Mapping) {
        if (marks.isNotEmpty() || scanRects.isNotEmpty()) clear()
        page = r; mapping = map
        invalidate()
    }

    private fun drawReading(canvas: Canvas, r: Rect) {
        val b = RectF(r.x - 8f * d, r.y - 6f * d, r.right + 8f * d, r.bottom + 6f * d)
        fill.shader = null; fill.color = Color.argb(26, 0, 229, 255)
        canvas.drawRoundRect(b, 6f * d, 6f * d, fill)
        glow.pathEffect = null; glow.color = Hud.CYAN; glow.alpha = 220; glow.setShadowLayer(6f * d, 0f, 0f, Hud.CYAN)
        glow.strokeWidth = 3f * d
        canvas.drawLine(b.left, b.top + 4f * d, b.left, b.bottom - 4f * d, glow)
        glow.strokeWidth = 1.6f * d
        corners(canvas, b, min(16f * d, b.height() / 3f))
    }

    /** In a tour: the item being pointed at, or -1 for ordinary marks. */
    private var tourFocus = -1

    /**
     * "Isa-isahin": every item as a small numbered tag, the one at [focus] locked on and named.
     * Stays until the tour moves on or ends (no time limit of its own).
     */
    fun showTour(items: List<PlacedMark>, focus: Int, map: Mapping) {
        val again = focus != tourFocus || marks.isEmpty()
        marks = items; mapping = map; tourFocus = focus; if (sights.size != items.size) sights = emptyList()
        page = null; hidden = false; tell()
        removeCallbacks(clearer)
        if (items.isEmpty()) { clear(); return }
        lifetimeMs = TOUR_LIFETIME_MS
        if (again) { shownAt = System.currentTimeMillis(); now = shownAt }
        if (!ticker.isStarted) ticker.start()
        invalidate()
    }

    /** Move existing marks (camera tracking, or following a scrolled screen) without replaying the lock-on. */
    fun update(newMarks: List<PlacedMark>, map: Mapping, sight: List<Sight> = emptyList()) {
        // In view again after none was: it locks on anew.
        if (tourFocus < 0 && tapped < 0 && marks.isNotEmpty() && marks.indices.none { sight(it) == Sight.SEEN } && (sight.isEmpty() || Sight.SEEN in sight)) relock()
        marks = newMarks; mapping = map; sights = sight; invalidate()
    }

    /** Plays the lock-on again without giving the marks a new life span. */
    private fun relock() { val lived = System.currentTimeMillis() - shownAt; lifetimeMs = max(1_000L, lifetimeMs - lived); shownAt = System.currentTimeMillis(); now = shownAt }

    /** The marks now on screen, in frame pixels (for following them). */
    val current: List<PlacedMark> get() = marks

    /** An "isa-isahin" tour is on: its marks move only with the tour. */
    val touring: Boolean get() = tourFocus >= 0

    fun clear() {
        marks = emptyList(); sights = emptyList(); scanRects = emptyList(); page = null; tapped = -1; tourFocus = -1; hidden = false
        ticker.cancel(); removeCallbacks(clearer); invalidate(); tell()
    }

    // ---- scanning: the HUD at work while TUC thinks ----------------------------------------------

    private var scanRects: List<Rect> = emptyList()
    private var scanAt = 0L

    /**
     * Shown the moment a question is asked, until the answer's marks arrive: a sweep runs down the
     * screen again and again, and each control lights up as the sweep passes it. [rects] are the
     * controls in frame pixels. Ends by itself after [SCAN_LIMIT_MS].
     */
    fun scan(rects: List<Rect>, map: Mapping) {
        if (marks.isNotEmpty()) return
        scanRects = rects.ifEmpty { listOf(Rect(0f, 0f, 1f, 1f)) }
        mapping = map
        scanAt = System.currentTimeMillis(); now = scanAt
        removeCallbacks(clearer)
        postDelayed(clearer, SCAN_LIMIT_MS)
        if (!ticker.isStarted) ticker.start()
    }

    fun stopScan() { if (marks.isEmpty() && scanRects.isNotEmpty()) clear() else scanRects = emptyList() }

    // ---- the user tapped what TUC pointed at ---------------------------------------------------------

    private var tapped = -1
    private var tappedAt = 0L

    /** Mark [i] was tapped: it flashes a check, everything fades, and the marks are gone. */
    fun confirmTap(i: Int) {
        if (i !in marks.indices || tapped >= 0) return
        tapped = i; tappedAt = System.currentTimeMillis()
        removeCallbacks(clearer)
        postDelayed(clearer, TAP_FADE_MS)
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); ticker.cancel() }

    /** Seconds since the marks appeared. */
    private val t: Float get() = (now - shownAt) / 1000f
    /** 0..1 over the first 0.65 s, eased: the lock-on. */
    private val lock: Float get() = ease((t / 0.65f).coerceIn(0f, 1f))
    /** The last half second fades everything out. */
    private val fade: Float get() = ((lifetimeMs / 1000f - t) / 0.5f).coerceIn(0f, 1f)

    /** A drawing error must not crash TUC (Android would turn it off): the marks go, the reason is kept. */
    override fun onDraw(canvas: Canvas) {
        try { drawAll(canvas) } catch (e: RuntimeException) { (context.applicationContext as? com.tuc6.app.TucApp)?.recordError(e); clear() }
    }

    private fun drawAll(canvas: Canvas) {
        now = System.currentTimeMillis()
        page?.let { drawReading(canvas, mapping.rect(it)); return }
        if (marks.isEmpty()) { if (scanRects.isNotEmpty()) drawScan(canvas); return }
        if (hidden) return
        val screen = free ?: Rect(0f, 0f, width.toFloat(), height.toFloat())
        if (tourFocus >= 0) { drawTour(canvas, screen); return }
        if (tapped >= 0) { drawTapped(canvas, marks.map { mapping.rect(it.rect) }); return }
        marks.forEachIndexed { i, m -> if (sight(i) == Sight.AWAY) edgeArrow(canvas, mapping.rect(m.rect), m.label, screen) }
        numbers = marks.indices.filter { sight(it) == Sight.SEEN }
        drawn = numbers.map { marks[it] }
        if (drawn.isEmpty()) return
        val targets = drawn.map { mapping.rect(it.rect) }
        spotlight(canvas, targets)
        drawSweep(canvas)
        targets.forEach { converge(canvas, it, screen) }
        // Many things, or two side by side: rings and name panels would pile up, so each gets
        // corner brackets, its number and a small name tag instead.
        if (crowded(targets)) { drawMany(canvas, targets, screen); return }
        // Every target is kept clear of every name panel, and each panel of the ones placed before it.
        val signs = mutableListOf<Rect>()
        drawn.forEachIndexed { i, m ->
            val r = targets[i]
            val avoid = targets.filterIndexed { j, _ -> j != i } + signs
            val approx = m.certainty == Certainty.APPROXIMATE
            val color = when (m.shape) { MarkShape.WRONG -> Hud.AMBER; else -> Hud.CYAN }
            val tag = "TGT·%02d ▸ %s".format(numbers[i] + 1, if (approx) "≈ APPROX" else "LOCKED")
            val sign: Rect? = when (m.shape) {
                MarkShape.ARROW -> { reticle(canvas, r, color, approx); callout(canvas, r, tag, m.label, color, screen, avoid) }
                MarkShape.CIRCLE -> { reticle(canvas, r, color, approx); if (m.label.isNotBlank()) callout(canvas, r, tag, m.label, color, screen, avoid) else null }
                MarkShape.BOX -> { brackets(canvas, r, color, approx, frame = true); if (m.label.isNotBlank()) callout(canvas, r, tag, m.label, color, screen, avoid) else null }
                MarkShape.UNDERLINE -> { underline(canvas, r, color); null }
                MarkShape.LINK -> { m.to?.let { link(canvas, r, mapping.rect(it)) }; null }
                MarkShape.WRONG -> { reticle(canvas, r, Hud.AMBER, approx); callout(canvas, r, "TGT·%02d ▸ CHECK".format(numbers[i] + 1), m.note.ifBlank { m.label }.let { "✕ $it" }, Hud.AMBER, screen, avoid) }
                MarkShape.RIGHT -> { tick(canvas, r); null }
            }
            sign?.let { signs += it }
        }
    }

    /** Five or more marks, or any two so close that their rings and panels would overlap. */
    private fun crowded(targets: List<Rect>): Boolean {
        val pointy = drawn.count { it.shape == MarkShape.ARROW || it.shape == MarkShape.CIRCLE || it.shape == MarkShape.BOX }
        if (pointy >= 5) return true
        // What each mark covers on the screen: its ring, or for a big target its bracket frame.
        val feet = targets.map { r ->
            if (isLarge(r)) r.inset(-12f * d)
            else Rect.around(r.center, radiusOf(r) + 12f * d)
        }
        for (i in feet.indices) for (j in i + 1 until feet.size) if (feet[i].intersect(feet[j]) != null) return true
        return false
    }

    /** Every target with brackets, a numbered disc and, where it fits, a small name tag under (or over) it. */
    private fun drawMany(canvas: Canvas, targets: List<Rect>, screen: Rect) {
        val tags = mutableListOf<Rect>()
        drawn.forEachIndexed { i, m ->
            val r = targets[i]
            val approx = m.certainty == Certainty.APPROXIMATE
            when (m.shape) {
                MarkShape.UNDERLINE -> underline(canvas, r, Hud.CYAN)
                MarkShape.LINK -> m.to?.let { link(canvas, r, mapping.rect(it)) }
                MarkShape.RIGHT -> tick(canvas, r)
                else -> brackets(canvas, r, if (m.shape == MarkShape.WRONG) Hud.AMBER else Hud.CYAN, approx, frame = false)
            }
        }
        drawn.forEachIndexed { i, m ->
            val r = targets[i]
            chip(canvas, r, numbers[i] + 1, m.certainty == Certainty.APPROXIMATE, current = true, corners = false)
            if (m.label.isNotBlank()) nameTag(canvas, r, m.label, targets.filterIndexed { j, _ -> j != i } + tags, screen)?.let { tags += it }
        }
    }

    /** A small glass tag with the name, below the target or above it; left out when it fits nowhere. */
    private fun nameTag(canvas: Canvas, r: Rect, label: String, avoid: List<Rect>, screen: Rect): Rect? {
        val text = if (label.length > 22) label.take(21) + "…" else label
        small.textSize = 12f * d
        val tw = small.measureText(text) + 14f * d
        val th = 20f * d
        val x = (r.center.x - tw / 2f).coerceIn(4f * d, screen.right - tw - 4f * d)
        val gap = 6f * d + 4f * d * (1f - lock)
        val spots = listOf(Rect(x, r.bottom + gap, tw, th), Rect(x, r.y - gap - th, tw, th))
        val spot = spots.firstOrNull { s -> screen.contains(s) && avoid.none { o -> o.intersect(s) != null } } ?: return null
        val box = RectF(spot.x, spot.y, spot.right, spot.bottom)
        val reveal = ease(((t - 0.3f) / 0.3f).coerceIn(0f, 1f))
        if (reveal <= 0f) return spot
        fill.shader = null; fill.color = Hud.GLASS_DEEP; fill.alpha = (225 * fade * reveal).toInt()
        canvas.drawRoundRect(box, 6f * d, 6f * d, fill)
        glow.pathEffect = null; glow.strokeWidth = 1.2f * d; setGlow(Hud.CYAN, (220 * reveal).toInt(), 4f)
        canvas.drawRoundRect(box, 6f * d, 6f * d, glow)
        small.color = Hud.TEXT; small.alpha = (255 * fade * reveal).toInt()
        canvas.drawText(text, spot.x + 7f * d, spot.y + th / 2f + small.textSize * 0.35f, small)
        return spot
    }

    /** The others as numbered tags first, then the current one on top with its reticle and name. */
    private fun drawTour(canvas: Canvas, screen: Rect) {
        if (tourFocus == 0) drawSweep(canvas)
        marks.forEachIndexed { i, m -> if (i != tourFocus && sight(i) == Sight.SEEN) chip(canvas, mapping.rect(m.rect), i + 1, m.certainty == Certainty.APPROXIMATE) }
        val m = marks.getOrNull(tourFocus) ?: return
        val r = mapping.rect(m.rect)
        when (sight(tourFocus)) { Sight.SEEN -> {} Sight.AWAY -> { edgeArrow(canvas, r, m.label, screen); return } Sight.LOST -> return }
        val approx = m.certainty == Certainty.APPROXIMATE
        val tag = "OBJ·%02d/%02d ▸ %s".format(tourFocus + 1, marks.size, if (approx) "≈ APPROX" else "LOCKED")
        reticle(canvas, r, Hud.CYAN, approx)
        // The name panel keeps clear of the other things and their numbers.
        val others = marks.filterIndexed { i, _ -> i != tourFocus }.map { mapping.rect(it.rect).let { o -> Rect(o.x - 4f * d, o.y - 4f * d, 30f * d, 30f * d) } }
        callout(canvas, r, tag, m.label, Hud.CYAN, screen, others)
        chip(canvas, r, tourFocus + 1, approx, current = true)
    }

    /** A thing waiting its turn: faint corners round it and its number in a small glass disc. */
    private fun chip(canvas: Canvas, r: Rect, n: Int, approx: Boolean, current: Boolean = false, corners: Boolean = !current) {
        if (corners) {
            val len = (min(r.w, r.h) * 0.25f).coerceIn(6f * d, 16f * d)
            glow.pathEffect = if (approx) DashPathEffect(floatArrayOf(4f * d, 4f * d), 0f) else null
            glow.strokeWidth = 1.4f * d; setGlow(Hud.CYAN, 120, 3f)
            canvas.drawPath(Path().apply {
                moveTo(r.x, r.y + len); lineTo(r.x, r.y); lineTo(r.x + len, r.y)
                moveTo(r.right - len, r.bottom); lineTo(r.right, r.bottom); lineTo(r.right, r.bottom - len)
            }, glow)
            glow.pathEffect = null
        }
        val rad = 11f * d
        val cx = (r.x + rad).coerceIn(rad, width - rad)
        val cy = (r.y + rad).coerceIn(rad, height - rad)
        fill.shader = null; fill.color = Hud.GLASS_DEEP; fill.alpha = (230 * fade).toInt()
        canvas.drawCircle(cx, cy, rad, fill)
        glow.strokeWidth = (if (current) 2f else 1.3f) * d; setGlow(if (current) Color.WHITE else Hud.CYAN, if (current) 255 else 200, 4f)
        canvas.drawCircle(cx, cy, rad, glow)
        head.color = if (current) Color.WHITE else Hud.CYAN; head.alpha = (255 * fade).toInt()
        head.textAlign = Paint.Align.CENTER
        canvas.drawText("$n", cx, cy + head.textSize * 0.36f, head)
        head.textAlign = Paint.Align.LEFT
    }

    /** It is outside the picture: a beating arrow at the edge, on the side it is on, with its name. */
    private fun edgeArrow(canvas: Canvas, r: Rect, label: String, screen: Rect) {
        val mid = screen.center
        val dir = (r.center - mid).normalized
        if (dir.length == 0f) return
        val box = screen.inset(34f * d)
        val k = min(if (dir.x != 0f) box.w / 2 / abs(dir.x) else Float.MAX_VALUE, if (dir.y != 0f) box.h / 2 / abs(dir.y) else Float.MAX_VALUE)
        val beat = sin(now / 180f) * 4f * d
        val tip = mid + dir * (k + beat)
        val side = dir.perpendicular
        glow.pathEffect = null; setGlow(Hud.AMBER, 245, 9f)
        for (n in 0..2) { // three chevrons, one behind the other
            val at = tip - dir * (n * 11f * d); val w = (15f - n * 3f) * d
            glow.strokeWidth = (3.4f - n * 0.8f) * d; glow.alpha = ((245 - n * 70) * fade).toInt()
            val a = at - dir * w + side * w; val b = at - dir * w - side * w
            canvas.drawPath(Path().apply { moveTo(a.x, a.y); lineTo(at.x, at.y); lineTo(b.x, b.y) }, glow)
        }
        small.textSize = 13f * d
        val text = if (label.length > 24) label.take(23) + "…" else label
        if (text.isBlank()) return
        val tw = small.measureText(text) + 18f * d; val th = 24f * d
        val c = tip - dir * (46f * d + abs(dir.x) * tw / 2)
        val x = (c.x - tw / 2).coerceIn(screen.x + 6f * d, max(screen.x + 6f * d, screen.right - tw - 6f * d)); val y = (c.y - th / 2).coerceIn(screen.y + 4f * d, max(screen.y + 4f * d, screen.bottom - th - 4f * d))
        fill.shader = null; fill.color = Hud.GLASS_DEEP; fill.alpha = (225 * fade).toInt()
        canvas.drawRoundRect(RectF(x, y, x + tw, y + th), 6f * d, 6f * d, fill)
        glow.strokeWidth = 1.3f * d; setGlow(Hud.AMBER, 210, 4f)
        canvas.drawRoundRect(RectF(x, y, x + tw, y + th), 6f * d, 6f * d, glow)
        small.color = Hud.TEXT; small.alpha = (255 * fade).toInt()
        canvas.drawText(text, x + 9f * d, y + th / 2 + small.textSize * 0.35f, small)
    }

    // ---- pieces -------------------------------------------------------------------------------------

    /** The rest of the screen dims, the targets stay clear: the eye goes straight to them. */
    private fun spotlight(canvas: Canvas, targets: List<Rect>) {
        val a = (105 * lock * fade * (1f - ((t - DIM_S) / 1.2f).coerceIn(0f, 1f))).toInt() // only at first: you must be able to read and use the screen
        if (a <= 0) return
        val hole = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            for (r in targets) {
                if (isLarge(r)) addRoundRect(RectF(r.x - 10f * d, r.y - 10f * d, r.right + 10f * d, r.bottom + 10f * d), 10f * d, 10f * d, Path.Direction.CW)
                else addCircle(r.center.x, r.center.y, radiusOf(r) + 6f * d, Path.Direction.CW)
            }
        }
        fill.color = Color.argb(a, 0, 6, 14)
        canvas.drawPath(hole, fill)
    }

    /** At lock-on, four corner brackets close in from the edges of the screen onto the target. */
    private fun converge(canvas: Canvas, r: Rect, screen: Rect) {
        val p = (t / 0.45f).coerceIn(0f, 1f)
        if (p >= 1f) return
        val e = ease(p)
        fun lerp(a: Float, b: Float) = a + (b - a) * e
        val pad = 14f * d
        val box = RectF(lerp(screen.x + pad, r.x - 6f * d), lerp(screen.y + pad, r.y - 6f * d), lerp(screen.right - pad, r.right + 6f * d), lerp(screen.bottom - pad, r.bottom + 6f * d))
        val len = 26f * d * (1f - 0.4f * e)
        glow.pathEffect = null; glow.strokeWidth = 2f * d; setGlow(Hud.CYAN, (230 * (1f - p * 0.6f)).toInt())
        corners(canvas, box, len)
    }

    private fun corners(canvas: Canvas, b: RectF, len: Float) {
        canvas.drawLine(b.left, b.top, b.left + len, b.top, glow); canvas.drawLine(b.left, b.top, b.left, b.top + len, glow)
        canvas.drawLine(b.right, b.top, b.right - len, b.top, glow); canvas.drawLine(b.right, b.top, b.right, b.top + len, glow)
        canvas.drawLine(b.left, b.bottom, b.left + len, b.bottom, glow); canvas.drawLine(b.left, b.bottom, b.left, b.bottom - len, glow)
        canvas.drawLine(b.right, b.bottom, b.right - len, b.bottom, glow); canvas.drawLine(b.right, b.bottom, b.right, b.bottom - len, glow)
    }

    /** While TUC thinks: a repeating sweep, controls lighting up as it passes, and a readout. */
    private fun drawScan(canvas: Canvas) {
        val st = (now - scanAt) / 1000f
        val cycle = 1.5f
        val p = (st % cycle) / cycle
        val y = height * p
        val band = 120f * d
        sweep.shader = LinearGradient(0f, y - band, 0f, y, Color.TRANSPARENT, Color.argb(55, 0, 229, 255), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, y - band, width.toFloat(), y, sweep)
        glow.pathEffect = null; glow.strokeWidth = 1.5f * d
        glow.color = Hud.CYAN; glow.alpha = 190; glow.setShadowLayer(7f * d, 0f, 0f, Hud.CYAN)
        canvas.drawLine(0f, y, width.toFloat(), y, glow)
        // Each control glows for a moment after the sweep line has passed over it.
        var lit = 0
        for (fr in scanRects) {
            val r = mapping.rect(fr)
            val since = (y - r.center.y) / height
            if (since < 0f || since > 0.25f) continue
            lit++
            val a = (200 * (1f - since / 0.25f)).toInt()
            glow.strokeWidth = 1.3f * d; glow.alpha = a; glow.setShadowLayer(4f * d, 0f, 0f, Hud.CYAN)
            corners(canvas, RectF(r.x - 3f * d, r.y - 3f * d, r.right + 3f * d, r.bottom + 3f * d), min(12f * d, min(r.w, r.h) / 2f + 3f * d))
        }
        // The readout, top left, with a blinking dot.
        head.color = Hud.CYAN; head.alpha = 230
        val dot = if (((st * 2).toInt() % 2) == 0) "●" else "○"
        canvas.drawText("$dot TUC ▸ SCANNING · ${scanRects.size} OBJ · %03d".format(((st * 37) % 1000).toInt()), 16f * d, 34f * d, head)
    }

    /** The user tapped the target: a check and a widening ring, then everything fades away. */
    private fun drawTapped(canvas: Canvas, targets: List<Rect>) {
        val r = targets.getOrNull(tapped) ?: return
        val p = ((now - tappedAt) / TAP_FADE_MS.toFloat()).coerceIn(0f, 1f)
        val a = (255 * (1f - p)).toInt()
        glow.pathEffect = null; glow.strokeWidth = 2.5f * d
        glow.color = Hud.CYAN; glow.alpha = a; glow.setShadowLayer(9f * d, 0f, 0f, Hud.CYAN)
        val rad = radiusOf(r) * (1f + p * 1.2f)
        canvas.drawCircle(r.center.x, r.center.y, rad, glow)
        val c = r.center; val k = radiusOf(r) * 0.45f
        val tick = Path().apply { moveTo(c.x - k, c.y); lineTo(c.x - k * 0.25f, c.y + k * 0.7f); lineTo(c.x + k, c.y - k * 0.7f) }
        glow.strokeWidth = 4f * d
        canvas.drawPath(tick, glow)
    }

    /** One cyan band sweeping down the screen as the HUD comes up. */
    private fun drawSweep(canvas: Canvas) {
        val p = t / 0.7f
        if (p >= 1f) return
        val y = height * p
        val band = 90f * d
        sweep.shader = LinearGradient(0f, y - band, 0f, y, Color.TRANSPARENT, Color.argb((70 * (1 - p)).toInt(), 0, 229, 255), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, y - band, width.toFloat(), y, sweep)
        glow.pathEffect = null; glow.strokeWidth = 1.5f * d; setGlow(Hud.CYAN, (200 * (1 - p)).toInt())
        canvas.drawLine(0f, y, width.toFloat(), y, glow)
    }

    private fun setGlow(color: Int, alpha: Int, blur: Float = 7f) {
        val a = (alpha * fade).toInt().coerceIn(0, 255)
        glow.color = color; glow.alpha = a
        glow.setShadowLayer(blur * d, 0f, 0f, Color.argb(a, Color.red(color), Color.green(color), Color.blue(color)))
    }

    private fun radiusOf(r: Rect) = max(22f * d, max(r.w, r.h) / 2f + 10f * d)

    /** Rows, cards and panels are too big for a ring: they get a bracket frame instead. */
    private fun isLarge(r: Rect) = max(r.w, r.h) > 150f * d

    /** Where the leader ends: just outside the ring, or on the frame of a large target. */
    private fun tipFor(r: Rect, from: Pt): Pt =
        if (isLarge(r)) ArrowLayout.edgePoint(r.inset(-8f * d), from)
        else r.center - (r.center - from).normalized * (radiusOf(r) + 6f * d)

    /** Rings shrink onto the target, then keep turning: outer pair one way, inner trio the other. */
    private fun reticle(canvas: Canvas, r: Rect, color: Int, approx: Boolean) {
        if (isLarge(r)) { brackets(canvas, r, color, approx, frame = true); return }
        val c = r.center
        val big = radiusOf(r) * (1f + 1.6f * (1f - lock)) * if (approx) 1.15f else 1f
        val a = (255 * lock).toInt()
        glow.pathEffect = if (approx) DashPathEffect(floatArrayOf(6f * d, 5f * d), 0f) else null
        glow.strokeWidth = 2.2f * d; setGlow(color, a)
        val outer = RectF(c.x - big, c.y - big, c.x + big, c.y + big)
        val spin = t * 60f
        canvas.drawArc(outer, spin, 70f, false, glow)
        canvas.drawArc(outer, spin + 180f, 70f, false, glow)
        val small = big - 7f * d
        glow.strokeWidth = 1.2f * d; setGlow(color, (a * 0.8f).toInt(), 4f)
        val inner = RectF(c.x - small, c.y - small, c.x + small, c.y + small)
        for (k in 0 until 3) canvas.drawArc(inner, -t * 90f + k * 120f, 40f, false, glow)
        glow.pathEffect = null
        // Compass ticks just outside the ring.
        glow.strokeWidth = 1.6f * d; setGlow(color, a, 3f)
        for (k in 0 until 4) {
            val ang = Math.toRadians(k * 90.0)
            val ox = kotlin.math.cos(ang).toFloat(); val oy = kotlin.math.sin(ang).toFloat()
            canvas.drawLine(c.x + ox * (big + 4f * d), c.y + oy * (big + 4f * d), c.x + ox * (big + 11f * d), c.y + oy * (big + 11f * d), glow)
        }
        // A pulsing core for small targets; brackets for anything with room.
        if (r.w < 60f * d && r.h < 60f * d) {
            fill.color = color; fill.alpha = (a * (0.55f + 0.45f * sin(t * 6f))).toInt().coerceIn(0, 255)
            canvas.drawCircle(c.x, c.y, 3.2f * d, fill)
        } else brackets(canvas, r, color, approx, frame = false)
    }

    /** Corner brackets that fly in from wide and settle on the rectangle. */
    private fun brackets(canvas: Canvas, r: Rect, color: Int, approx: Boolean, frame: Boolean) {
        val spread = 24f * d * (1f - lock) + 4f * d
        val b = RectF(r.x - spread, r.y - spread, r.right + spread, r.bottom + spread)
        val len = (min(r.w, r.h) * 0.3f).coerceIn(9f * d, 24f * d)
        if (frame) {
            fill.color = Hud.CYAN_FAINT; fill.alpha = (45 * lock * fade).toInt()
            canvas.drawRect(b, fill)
            glow.strokeWidth = 1f * d; glow.pathEffect = DashPathEffect(floatArrayOf(4f * d, 6f * d), -t * 30f * d); setGlow(color, (140 * lock).toInt(), 3f)
            canvas.drawRect(b, glow)
        }
        glow.pathEffect = if (approx) DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f) else null
        glow.strokeWidth = 2.6f * d; setGlow(color, (255 * lock).toInt())
        val p = Path().apply {
            moveTo(b.left, b.top + len); lineTo(b.left, b.top); lineTo(b.left + len, b.top)
            moveTo(b.right - len, b.top); lineTo(b.right, b.top); lineTo(b.right, b.top + len)
            moveTo(b.right, b.bottom - len); lineTo(b.right, b.bottom); lineTo(b.right - len, b.bottom)
            moveTo(b.left + len, b.bottom); lineTo(b.left, b.bottom); lineTo(b.left, b.bottom - len)
        }
        canvas.drawPath(p, glow)
        glow.pathEffect = null
    }

    /** Glass panel placed by bigarrow's layout, joined to the reticle by an elbowed leader with flowing light. */
    /** Draws the name panel and its leader; returns where the panel sits, so the next one keeps clear of it. */
    private fun callout(canvas: Canvas, r: Rect, tag: String, label: String, color: Int, screen: Rect, others: List<Rect>): Rect {
        val lines = wrap(label.ifBlank { "TARGET" }, min(width * 0.62f, 290f * d))
        val panelW = max(lines.maxOf { body.measureText(it) }, head.measureText(tag)) + 26f * d
        val panelH = 12f * d + head.textSize + 6f * d + lines.size * body.textSize * 1.3f + 8f * d
        val a = ArrowLayout.layout(r, panelW, panelH, screen, others, 3f * d)
        val c = r.center
        val tail = a.tail
        val elbow = if (abs(c.x - tail.x) > abs(c.y - tail.y)) Pt(tail.x + (c.x - tail.x) * 0.35f, tail.y) else Pt(tail.x, tail.y + (c.y - tail.y) * 0.35f)
        val tip = tipFor(r, elbow)
        val leader = Path().apply { moveTo(tail.x, tail.y); lineTo(elbow.x, elbow.y); lineTo(tip.x, tip.y) }
        val draw = ease(((t - 0.25f) / 0.45f).coerceIn(0f, 1f))
        if (draw > 0f) {
            val pm = PathMeasure(leader, false)
            val part = Path().also { pm.getSegment(0f, pm.length * draw, it, true) }
            glow.strokeWidth = 1.8f * d; setGlow(color, 230)
            canvas.drawPath(part, glow)
            if (draw >= 1f) {
                glow.strokeWidth = 3f * d; glow.pathEffect = DashPathEffect(floatArrayOf(2f * d, 16f * d), -t * 60f * d); setGlow(Color.WHITE, 220, 5f)
                canvas.drawPath(leader, glow); glow.pathEffect = null
                chevron(canvas, elbow, tip, color)
            }
            fill.color = color; fill.alpha = (255 * fade).toInt(); canvas.drawCircle(tail.x, tail.y, 3f * d, fill)
        }
        panel(canvas, a.sign, tag, lines, color, ease(((t - 0.4f) / 0.35f).coerceIn(0f, 1f)))
        return a.sign
    }

    private fun chevron(canvas: Canvas, from: Pt, tip: Pt, color: Int) {
        val dir = (tip - from).normalized
        val back = tip - dir * (9f * d)
        val side = dir.perpendicular * (6f * d)
        val p = Path().apply { moveTo(back.x + side.x, back.y + side.y); lineTo(tip.x, tip.y); lineTo(back.x - side.x, back.y - side.y) }
        glow.strokeWidth = 2.2f * d; setGlow(color, 255)
        canvas.drawPath(p, glow)
    }

    private fun panel(canvas: Canvas, s: Rect, tag: String, lines: List<String>, color: Int, reveal: Float) {
        if (reveal <= 0f) return
        val box = RectF(s.x, s.y, s.x + s.w * reveal, s.bottom)
        val path = Hud.chamfer(box, 10f * d)
        fill.shader = LinearGradient(0f, box.top, 0f, box.bottom, Hud.GLASS, Hud.GLASS_DEEP, Shader.TileMode.CLAMP)
        fill.alpha = (255 * fade).toInt()
        canvas.drawPath(path, fill)
        fill.shader = null
        glow.strokeWidth = 1.4f * d; setGlow(color, 255, 6f)
        canvas.drawPath(path, glow)
        if (reveal < 1f) return
        canvas.save(); canvas.clipPath(path)
        head.color = color; head.alpha = (255 * fade).toInt()
        var y = s.y + 10f * d + head.textSize
        canvas.drawText(tag, s.x + 13f * d, y, head)
        y += 6f * d
        fill.color = color; fill.alpha = (110 * fade).toInt()
        canvas.drawRect(s.x + 13f * d, y - 2f * d, s.right - 13f * d, y - 1f * d, fill)
        body.alpha = (255 * fade).toInt()
        body.setShadowLayer(4f * d, 0f, 0f, Hud.CYAN_SOFT)
        for (l in lines) { y += body.textSize * 1.3f; canvas.drawText(l, s.x + 13f * d, y - 3f * d, body) }
        canvas.restore()
    }

    private fun underline(canvas: Canvas, r: Rect, color: Int) {
        val y = r.bottom + 4f * d
        val end = r.x + r.w * lock
        glow.strokeWidth = 2.4f * d; setGlow(color, 255)
        canvas.drawLine(r.x, y, end, y, glow)
        glow.strokeWidth = 1.6f * d
        canvas.drawLine(r.x, y - 5f * d, r.x, y + 5f * d, glow)
        if (lock >= 1f) canvas.drawLine(end, y - 5f * d, end, y + 5f * d, glow)
    }

    private fun link(canvas: Canvas, from: Rect, to: Rect) {
        val a = ArrowLayout.edgePoint(from.inset(-6f * d), to.center)
        val b = ArrowLayout.edgePoint(to.inset(-6f * d), from.center)
        glow.strokeWidth = 2f * d; glow.pathEffect = DashPathEffect(floatArrayOf(8f * d, 6f * d), -t * 40f * d); setGlow(Hud.CYAN, (255 * lock).toInt())
        canvas.drawLine(a.x, a.y, b.x, b.y, glow); glow.pathEffect = null
        chevron(canvas, a, b, Hud.CYAN)
        brackets(canvas, from, Hud.CYAN, approx = false, frame = false)
        brackets(canvas, to, Hud.CYAN, approx = false, frame = false)
    }

    private fun tick(canvas: Canvas, r: Rect) {
        val x = r.right + 8f * d; val y = r.center.y
        val p = Path().apply { moveTo(x, y); lineTo(x + 7f * d, y + 8f * d); lineTo(x + 22f * d, y - 12f * d) }
        glow.strokeWidth = 3f * d; setGlow(Hud.CYAN, (255 * lock).toInt())
        canvas.drawPath(p, glow)
    }

    /** At most three lines that fit [maxW]. */
    private fun wrap(s: String, maxW: Float): List<String> {
        val out = mutableListOf<String>()
        var rest = s.trim()
        while (rest.isNotEmpty() && out.size < 3) {
            var n = body.breakText(rest, true, maxW, null)
            if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > 0 }?.let { n = it }
            out += rest.substring(0, n).trim()
            rest = rest.substring(n).trim()
        }
        if (rest.isNotEmpty()) out[out.lastIndex] = out.last().dropLast(1) + "…"
        return out.ifEmpty { listOf("TARGET") }
    }

    private fun ease(x: Float) = 1f - (1f - x) * (1f - x) * (1f - x)

    companion object {
        private const val SCAN_LIMIT_MS = 25_000L
        private const val TAP_FADE_MS = 650L
        private const val DIM_S = 4f
        private const val CALM_AFTER_MS = 9_000L
        private const val CALM_FRAME_MS = 90L
        const val TOUR_LIFETIME_MS = 60 * 60_000L
    }
}

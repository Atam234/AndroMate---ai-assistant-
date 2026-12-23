package com.tuc6.core.vision

import com.tuc6.core.model.Rect
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Keeps marks on the things they were put on while the camera moves.
 *
 * An answer about a picture comes seconds later, and by then the hand has moved. So every picture
 * that is asked about is kept ([mark]), and from then on TUC follows how the view moves on from it
 * ([Flow], helped by the motion sensors, [Aim]). When the answer comes ([pin]) each thing is put
 * where the view has gone, and then looked for right there: what it looked like in the asked picture
 * is compared with what is there now. That comparison is made again in every picture. So a mark
 * is never carried along onto something else: what no longer looks like the thing is LOST, its mark
 * is hidden, and it is searched for until it is back in view.
 */
class SceneTracker {
    enum class State {
        /** It is there. */
        SEEN,
        /** It is outside the picture; the place says which way. */
        AWAY,
        /** It should be in view and is not recognised: draw nothing. */
        LOST,
    }

    /** [rect]: in shares of the picture (0..1); beyond them when it is AWAY. */
    data class Seen(val rect: Rect, val state: State, val score: Float)

    /** A picture that is being asked about, and how the view has moved since. */
    class Key internal constructor(internal val picture: Picture, internal val aim: Aim?) {
        internal var toNow = Similar.NONE
        /** The way from it to now was followed without a break. */
        internal var whole = true
    }

    /** One thing: how it looked, and where it is. */
    private class Pin(val look: Template, val tint: FloatArray?, val w: Float, val h: Float) {
        var x = 0f; var y = 0f; var s = 1f; var turn = 0f
        var state = State.LOST
        var score = 0f
        /** How it looked a moment ago: things change as you walk round them. */
        var lately: Template? = null
        var latelyAt = 0
        var misses = 0
        var tries = 0
        var bearing: FloatArray? = null
        /** Smoothed, for the eye. */
        var ox = 0f; var oy = 0f; var os = 1f
    }

    private var last: Picture? = null
    private var lastAim: Aim? = null
    private val keys = ArrayList<Key>()
    private var pins: List<Pin> = emptyList()
    private var count = 0

    /** Pictures in a row whose move could not be made out (a blur, a covered lens). */
    var blind = 0; private set
    val busy: Boolean @Synchronized get() = pins.isNotEmpty() || keys.isNotEmpty()

    /** The next camera picture. Returns where the pinned things are now. */
    @Synchronized fun next(p: Picture, aim: Aim? = null): List<Seen> {
        val was = last; val wasAim = lastAim
        last = p; lastAim = aim; count++
        if (was == null || was.w != p.w || was.h != p.h || !(pins.isNotEmpty() || keys.isNotEmpty())) return seen()
        val turned = turned(wasAim, aim, p)
        var m = Flow.between(was, p, turned)
        if (!m.sure && turned != null) m = Flow.between(was, p) // the sensors may be off: once more without them
        blind = if (m.sure) 0 else blind + 1
        val by = if (m.sure) m.by else turned?.let { byTurn(it, p) }
        for (k in keys) if (by == null) k.whole = false else k.toNow = k.toNow.then(by)
        // Searching the whole picture is the slow part: a few things at a time, each in its turn.
        pins.forEachIndexed { i, n -> step(n, p, by, m.sure, aim, maySearch = pins.size <= AT_ONCE || (i + count) % ((pins.size + 1) / AT_ONCE) == 0) }
        return seen()
    }

    /** The picture of now is being asked about. */
    @Synchronized fun mark(): Key? {
        val k = Key(last ?: return null, lastAim)
        keys += k
        while (keys.size > MOST_KEYS) keys.removeAt(0).whole = false
        return k
    }

    /** The answer: [rects] are places in the picture of [key], in shares of it. They replace what was pinned, unless [more]. */
    @Synchronized fun pin(key: Key, rects: List<Rect>, more: Boolean = false): List<Seen> {
        val now = last ?: return emptyList()
        val p = key.picture
        val aim = lastAim
        pins = (if (more) pins else emptyList()) + rects.map { r ->
            val x = (r.x + r.w / 2) * p.w; val y = (r.y + r.h / 2) * p.h
            Pin(Template.of(p, x, y, max(2f, r.w * p.w), max(2f, r.h * p.h), 1f, 0f), tint(p, r), r.w * p.w, r.h * p.h).also { n ->
                n.bearing = key.aim?.bearing(r.x + r.w / 2, r.y + r.h / 2, p.h.toFloat() / p.w)
                n.x = key.toNow.x(x, y); n.y = key.toNow.y(x, y)
                n.s = key.toNow.scale.coerceIn(0.4f, 2.5f); n.turn = key.toNow.angle
                if (!key.whole) byBearing(n, now, aim)
                if (inside(n, now)) {
                    if (n.look.plain) n.state = if (key.whole) State.SEEN else State.LOST
                    else if (!lock(n, now, WIDE, GOOD) && !search(n, now, all = true)) { n.state = if (key.whole && blind == 0) State.SEEN else State.LOST; n.misses = PATIENCE / 2 }
                } else n.state = State.AWAY
                settle(n, now, aim); n.ox = n.x; n.oy = n.y; n.os = n.s
            }
        }
        return seen()
    }

    /** Nothing is pointed at any more. */
    @Synchronized fun clear() { pins = emptyList() }
    /** The answer has come, or will not. */
    @Synchronized fun release(key: Key?) { keys.remove(key) }

    @Synchronized fun seen(): List<Seen> {
        val p = last ?: return emptyList()
        return pins.map { n -> Seen(Rect((n.ox - n.w * n.os / 2) / p.w, (n.oy - n.h * n.os / 2) / p.h, n.w * n.os / p.w, n.h * n.os / p.h), n.state, n.score) }
    }

    // ---- one thing, one picture further ----------------------------------------------------------------

    private fun step(n: Pin, p: Picture, by: Similar?, sure: Boolean, aim: Aim?, maySearch: Boolean) {
        if (by != null) {
            val nx = by.x(n.x, n.y); val ny = by.y(n.x, n.y)
            n.x = nx; n.y = ny; n.s = (n.s * by.scale).coerceIn(0.25f, 4f); n.turn += by.angle
        }
        if (n.state != State.SEEN || !sure) byBearing(n, p, aim)
        when {
            !inside(n, p) -> { n.state = State.AWAY; n.score = 0f; n.misses = 0 }
            n.look.plain -> if (sure) { if (n.state != State.LOST) n.state = State.SEEN } else if (++n.misses > PATIENCE) n.state = State.LOST
            n.state == State.SEEN -> {
                if (lock(n, p, if (sure) TIGHT else WIDE, if (sure) FAIR else GOOD)) n.misses = 0
                // The view was followed for certain and the thing only looks different for a moment (a hand, a shadow).
                else if (++n.misses > (if (sure) PATIENCE else PATIENCE / 3)) { n.state = State.LOST; n.tries = 0 }
            }
            else -> if (lock(n, p, WIDE, GOOD) || (maySearch && search(n, p, all = false))) { n.misses = 0 } else n.state = State.LOST
        }
        settle(n, p, aim)
    }

    /** The sensors say where it should be. */
    private fun byBearing(n: Pin, p: Picture, aim: Aim?) {
        val b = n.bearing ?: return
        val at = aim?.place(b, p.h.toFloat() / p.w) ?: return
        n.x = at[0] * p.w; n.y = at[1] * p.h
    }

    /** What is remembered of a thing that is in sight, and the place to draw it at. */
    private fun settle(n: Pin, p: Picture, aim: Aim?) {
        if (n.state == State.SEEN && n.misses == 0) {
            aim?.let { n.bearing = it.bearing(n.x / p.w, n.y / p.h, p.h.toFloat() / p.w) }
            // Learnt anew only while it still looks like what was asked about: else it would learn what took its place.
            if (!n.look.plain && n.score > FAIR && count - n.latelyAt >= RENEW && n.look.like(p, n.x, n.y, n.s, n.turn, false) > ANCHOR) {
                n.lately = Template.of(p, n.x, n.y, n.w * n.s, n.h * n.s, n.s, n.turn); n.latelyAt = count
            }
        }
        val far = abs(n.x - n.ox) + abs(n.y - n.oy)
        val k = if (n.state != State.SEEN || far > 5f) 1f else 0.35f + 0.13f * far
        n.ox += (n.x - n.ox) * k; n.oy += (n.y - n.oy) * k; n.os += (n.s - n.os) * 0.4f
    }

    private fun inside(n: Pin, p: Picture) = n.x > -n.w * n.s * 0.15f && n.y > -n.h * n.s * 0.15f && n.x < p.w + n.w * n.s * 0.15f && n.y < p.h + n.h * n.s * 0.15f

    /** Looks for it close to where it should be. True when what is there looks like it. */
    private fun lock(n: Pin, p: Picture, reach: Float, least: Float): Boolean {
        var bx = n.x; var by = n.y; var bs = n.s; var best = -1f
        fun score(x: Float, y: Float, s: Float, coarse: Boolean): Float {
            val a = n.look.like(p, x, y, s, n.turn, coarse)
            val b = n.lately?.like(p, x, y, s, n.turn, coarse) ?: -1f
            return max(a, b * 0.97f)
        }
        val step = if (reach > 8f) 3f else 2f
        var dy = -reach
        while (dy <= reach) { var dx = -reach; while (dx <= reach) {
            // Of two equal places the nearer one.
            val v = score(n.x + dx, n.y + dy, n.s, true) - (abs(dx) + abs(dy)) * 0.002f
            if (v > best) { best = v; bx = n.x + dx; by = n.y + dy }
            dx += step
        }; dy += step }
        var d = step / 2
        best = score(bx, by, bs, false)
        while (d >= 0.24f) {
            val cx = bx; val cy = by
            for (j in -1..1) for (i in -1..1) { if (i == 0 && j == 0) continue; val v = score(cx + i * d, cy + j * d, bs, false); if (v > best) { best = v; bx = cx + i * d; by = cy + j * d } }
            d /= 2
        }
        for (k in SIZES) { val v = score(bx, by, n.s * k, false); if (v > best + 0.004f) { best = v; bs = n.s * k } }
        n.score = best
        if (best < least) return false
        // The surroundings alone are not enough: the thing itself must be there.
        val itself = max(n.look.itself(p, bx, by, bs, n.turn), n.lately?.itself(p, bx, by, bs, n.turn) ?: -1f)
        if (itself < ITSELF) { n.score = itself.coerceAtLeast(0f); return false }
        n.x = bx; n.y = by; n.s = bs; n.state = State.SEEN
        return true
    }

    /** Looks for it in the whole picture, one size at a time ([all]: every size now). */
    private fun search(n: Pin, p: Picture, all: Boolean): Boolean {
        if (n.look.plain) return false
        val l = min(2, p.levels.size - 1); val q = 1 shl l
        val sizes = if (all) SEARCH_SIZES.toList() else listOf(SEARCH_SIZES[n.tries++ % SEARCH_SIZES.size])
        val hx = n.x; val hy = n.y; val hs = n.s; val hstate = n.state
        for (k in sizes) {
            val s = (n.lately?.let { hs } ?: 1f) * k
            var best = -1f; var bx = 0f; var by = 0f
            val scores = ArrayList<FloatArray>()
            var y = q / 2f
            while (y < p.h) { var x = q / 2f; while (x < p.w) {
                val v = n.look.like(p, x, y, s, n.turn, true, l)
                if (v > 0.45f) scores += floatArrayOf(x, y, v)
                if (v > best) { best = v; bx = x; by = y }
                x += q
            }; y += q }
            if (best < 0.55f) continue
            val away = max(n.look.reach * s * 0.6f, 12f)
            val second = scores.filter { abs(it[0] - bx) > away || abs(it[1] - by) > away }.maxOfOrNull { it[2] } ?: 0f
            n.x = bx; n.y = by; n.s = s
            // It must look right close up, be the only one like it, and have its colour.
            if (lock(n, p, 4f, SURE) && best - second > 0.06f && tinted(n, p)) return true
            n.x = hx; n.y = hy; n.s = hs; n.state = hstate
        }
        n.x = hx; n.y = hy; n.s = hs; n.state = hstate
        return false
    }

    private fun tint(p: Picture, r: Rect): FloatArray? {
        val u = p.u ?: return null; val v = p.v ?: return null
        val x = r.x + r.w / 4; val y = r.y + r.h / 4
        return floatArrayOf(u.mean(x, y, r.w / 2, r.h / 2), v.mean(x, y, r.w / 2, r.h / 2))
    }

    private fun tinted(n: Pin, p: Picture): Boolean {
        val was = n.tint ?: return true
        val w = n.w * n.s / p.w; val h = n.h * n.s / p.h
        val now = tint(p, Rect(n.x / p.w - w / 2, n.y / p.h - h / 2, w, h)) ?: return true
        return abs(was[0] - now[0]) + abs(was[1] - now[1]) < MOST_TINT
    }

    private fun turned(a: Aim?, b: Aim?, p: Picture): ((Float, Float) -> Pair<Float, Float>)? {
        if (a == null || b == null) return null
        val tall = p.h.toFloat() / p.w
        return { x, y -> b.place(a.bearing(x / p.w, y / p.h, tall), tall).let { it[0] * p.w to it[1] * p.h } }
    }

    /** The turn of the phone as a move of the picture, read off at its middle. */
    private fun byTurn(t: (Float, Float) -> Pair<Float, Float>, p: Picture): Similar {
        val x = p.w / 2f; val y = p.h / 2f; val d = 20f
        val (ax, ay) = t(x - d, y); val (bx, by) = t(x + d, y)
        val ca = (bx - ax) / (2 * d); val cb = (by - ay) / (2 * d)
        val (mx, my) = t(x, y)
        return Similar(ca, cb, mx - (ca * x - cb * y), my - (cb * x + ca * y))
    }

    /** What a thing and its close surroundings look like: a grid of brightness values, compared whatever the light. */
    private class Template(
        private val v: FloatArray, private val stepX: Float, private val stepY: Float, private val s0: Float, private val turn0: Float,
        /** How many samples from the middle the thing itself reaches. */
        private val inX: Float, private val inY: Float,
        val plain: Boolean,
    ) {
        /** Half its size, in pixels at size 1. */
        val reach: Float get() = max(stepX, stepY) * N / 2 / s0

        /** The same for the thing alone, without what is round it. 1 when it has no features of its own to judge by. */
        fun itself(p: Picture, x: Float, y: Float, s: Float, turn: Float): Float {
            var a = 0f; var b = 0f; var n = 0
            for (j in 0 until N) for (i in 0 until N) if (abs(i - MID) <= inX && abs(j - MID) <= inY) { val t = v[j * N + i]; a += t; b += t * t; n++ }
            if (n < 9 || b / n - (a / n) * (a / n) < PLAIN * PLAIN) return 1f
            return like(p, x, y, s, turn, coarse = false, inside = true)
        }

        /** 1 = the same, 0 = nothing alike. ([s], [turn]: size and turn against the asked picture.) */
        fun like(p: Picture, x: Float, y: Float, s: Float, turn: Float, coarse: Boolean, level: Int = -1, inside: Boolean = false): Float {
            val k = s / s0; val a = turn - turn0
            val every = if (coarse) 2 else 1
            val l = if (level >= 0) level else levelFor(min(stepX, stepY) * k * every, p)
            val g = p.levels[l]; val q = 1f / (1 shl l)
            val c = cos(a) * k * q; val sn = sin(a) * k * q
            val mx = (x + 0.5f) * q - 0.5f; val my = (y + 0.5f) * q - 0.5f
            var sa = 0f; var sb = 0f; var aa = 0f; var bb = 0f; var ab = 0f; var n = 0
            var all = 0
            var j = every / 2
            while (j < N) {
                val gy = (j - MID) * stepY
                var i = every / 2
                while (i < N) {
                    if (inside && (abs(i - MID) > inX || abs(j - MID) > inY)) { i += every; continue }
                    all++
                    val gx = (i - MID) * stepX
                    val px = mx + c * gx - sn * gy; val py = my + sn * gx + c * gy
                    // What hangs over the edge of the picture does not count.
                    if (px >= -0.5f && py >= -0.5f && px <= g.w - 0.5f && py <= g.h - 0.5f) {
                        val b = g.at(px, py); val t = v[j * N + i]
                        sa += t; sb += b; aa += t * t; bb += b * b; ab += t * b; n++
                    }
                    i += every
                }
                j += every
            }
            if (n < all * 0.45f) return -1f
            val va = aa - sa * sa / n; val vb = bb - sb * sb / n
            if (va < n * 2f || vb < n * 2f) return 0f
            return (ab - sa * sb / n) / sqrt(va * vb)
        }

        companion object {
            const val N = 20
            const val MID = (N - 1) / 2f
            private const val MARGIN = 1.3f
            private const val LEAST = 26f

            private fun levelFor(step: Float, p: Picture): Int { var l = 0; while (l < p.levels.size - 1 && step / (1 shl l) > 1.7f) l++; return l }

            fun of(p: Picture, x: Float, y: Float, w: Float, h: Float, s: Float, turn: Float): Template {
                // A small thing is recognised by what is round it.
                val sx = max(w * MARGIN, LEAST * s) / N; val sy = max(h * MARGIN, LEAST * s) / N
                val l = levelFor(min(sx, sy), p); val g = p.levels[l]; val q = 1f / (1 shl l)
                val c = cos(turn); val sn = sin(turn)
                var sum = 0f; var sq = 0f
                val v = FloatArray(N * N) { o ->
                    val gx = (o % N - MID) * sx; val gy = (o / N - MID) * sy
                    g.at((x + c * gx - sn * gy + 0.5f) * q - 0.5f, (y + sn * gx + c * gy + 0.5f) * q - 0.5f).also { sum += it; sq += it * it }
                }
                val spread = sqrt(max(0f, sq / v.size - (sum / v.size) * (sum / v.size)))
                // The samples of [of] are taken turned already, so they lie straight at [turn].
                return Template(v, sx, sy, s, turn, w / 2 / sx, h / 2 / sy, plain = spread < PLAIN)
            }
            private const val PLAIN = 3.5f
        }
    }

    private companion object {
        const val MOST_KEYS = 4
        const val AT_ONCE = 2
        const val TIGHT = 6f
        const val WIDE = 15f
        const val FAIR = 0.55f
        const val GOOD = 0.68f
        const val SURE = 0.76f
        const val ANCHOR = 0.45f
        const val ITSELF = 0.4f
        /** Pictures it may look different before it counts as lost (well under a second). */
        const val PATIENCE = 12
        const val RENEW = 8
        const val MOST_TINT = 26f
        val SIZES = floatArrayOf(0.95f, 0.98f, 1.02f, 1.05f)
        val SEARCH_SIZES = floatArrayOf(1f, 0.82f, 1.22f, 0.67f, 1.5f)
    }
}

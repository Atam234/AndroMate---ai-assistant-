package com.tuc6.core

import com.tuc6.core.model.Rect
import com.tuc6.core.vision.Aim
import com.tuc6.core.vision.Picture
import com.tuc6.core.vision.Plane
import com.tuc6.core.vision.SceneTracker
import com.tuc6.core.vision.SceneTracker.State
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A made-up street, looked at through a camera that moves: the test knows where everything really is. */
class SceneTrackerTest {
    private val W = 240; private val H = 320
    private val sw = 1100; private val sh = 800

    /** Boxes, bars and blobs of all sizes on a rough ground, with a bin at [bin]. */
    private val bin = Rect(520f, 380f, 46f, 80f)
    private fun street(seed: Int, withBin: Boolean = true): FloatArray {
        val r = Random(seed)
        val g = FloatArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) g[y * sw + x] = 95f + 30f * sin(x * 0.011f + seed) + 22f * cos(y * 0.017f)
        fun box(x: Int, y: Int, w: Int, h: Int, v: Float) { for (j in maxOf(0, y) until minOf(sh, y + h)) for (i in maxOf(0, x) until minOf(sw, x + w)) g[j * sw + i] = v }
        repeat(260) { box(r.nextInt(sw), r.nextInt(sh), 6 + r.nextInt(70), 4 + r.nextInt(60), 20f + r.nextInt(215)) }
        for (i in g.indices) g[i] += r.nextFloat() * 14f - 7f
        if (withBin) {
            val x = bin.x.toInt(); val y = bin.y.toInt()
            box(x, y, 46, 80, 70f); box(x - 4, y, 54, 9, 40f); box(x + 14, y + 28, 18, 18, 190f); box(x + 5, y + 70, 9, 10, 15f); box(x + 32, y + 70, 9, 10, 15f)
        }
        return g
    }

    /** The camera's middle looks at ([x], [y]) of the street, [zoom] times as big, turned by [roll]. */
    private data class Cam(val x: Float, val y: Float, val zoom: Float = 1f, val roll: Float = 0f)

    private fun shoot(s: FloatArray, c: Cam, light: Float = 0f, noise: Random? = null, blur: Float = 0f): Picture {
        val d = FloatArray(W * H)
        val ca = cos(-c.roll) / c.zoom; val sa = sin(-c.roll) / c.zoom
        val steps = if (blur > 0f) 7 else 1
        val p = Plane(sw, sh, s)
        for (j in 0 until H) for (i in 0 until W) {
            val dx = i - W / 2f; val dy = j - H / 2f
            var v = 0f
            for (k in 0 until steps) v += p.at(c.x + ca * dx - sa * dy + if (steps > 1) (k / 6f - 0.5f) * blur else 0f, c.y + sa * dx + ca * dy)
            d[j * W + i] = (v / steps + light + (noise?.let { it.nextFloat() * 10f - 5f } ?: 0f)).coerceIn(0f, 255f)
        }
        return Picture(Plane(W, H, d))
    }

    /** Where a place of the street is in the picture. */
    private fun at(c: Cam, x: Float, y: Float): Pair<Float, Float> {
        val dx = (x - c.x) * c.zoom; val dy = (y - c.y) * c.zoom
        return W / 2f + cos(c.roll) * dx - sin(c.roll) * dy to H / 2f + sin(c.roll) * dx + cos(c.roll) * dy
    }
    private fun rectOf(c: Cam): Rect { val (x, y) = at(c, bin.x + bin.w / 2, bin.y + bin.h / 2); return Rect((x - bin.w * c.zoom / 2) / W, (y - bin.h * c.zoom / 2) / H, bin.w * c.zoom / W, bin.h * c.zoom / H) }
    private fun off(s: SceneTracker.Seen, c: Cam): Float { val (x, y) = at(c, bin.x + bin.w / 2, bin.y + bin.h / 2); return hypot(s.rect.center.x * W - x, s.rect.center.y * H - y) }

    @Test fun theArrowStaysOnItWhileTheHandMovesOn() {
        val s = street(1); val r = Random(5); val t = SceneTracker()
        var c = Cam(530f, 400f)
        t.next(shoot(s, c, noise = r)); val key = t.mark()!!
        // Two seconds pass before the answer comes; the hand pans, comes closer and tilts meanwhile.
        for (i in 1..45) { c = Cam(530f - i * 1.6f, 400f + 14f * sin(i * 0.2f), 1f + i * 0.004f, 0.10f * sin(i * 0.1f)); t.next(shoot(s, c, light = i * 0.5f, noise = r)) }
        val first = t.pin(key, listOf(rectOf(Cam(530f, 400f)))).single()
        assertEquals(State.SEEN, first.state)
        assertTrue(off(first, c) < 4f, "after the answer: ${off(first, c)}")
        var worst = 0f
        for (i in 46..160) {
            c = Cam(458f + (i - 45) * 1.5f, 400f + 30f * sin(i * 0.13f), 1.18f + 0.15f * sin(i * 0.05f), 0.15f * sin(i * 0.07f))
            val now = t.next(shoot(s, c, light = 22f - i * 0.2f, noise = r)).single()
            assertEquals(State.SEEN, now.state, "picture $i")
            worst = maxOf(worst, off(now, c))
        }
        assertTrue(worst < 6f, "worst $worst")
    }

    @Test fun itIsNeverCarriedOntoSomethingElse() {
        val s = street(2); val r = Random(6); val t = SceneTracker()
        var c = Cam(540f, 420f)
        t.next(shoot(s, c, noise = r)); val key = t.mark()!!
        t.pin(key, listOf(rectOf(c)))
        // The camera swings to the far end of the street and looks at things there for a while.
        for (i in 1..60) { c = Cam(540f - i * 6.5f, 420f - i * 2f); t.next(shoot(s, c, noise = r)) }
        for (i in 1..40) {
            val now = t.next(shoot(s, Cam(c.x + 3f * sin(i * 0.5f), c.y), noise = r)).single()
            assertTrue(now.state != State.SEEN, "picture $i shows it at ${now.rect}")
        }
        // Away to the right, where it really is.
        assertTrue(t.seen().single().let { it.state == State.AWAY && it.rect.center.x > 1f }, "${t.seen()}")
        // And back: the mark is on it again.
        for (i in 60 downTo 0) { c = Cam(540f - i * 6.5f, 420f - i * 2f); t.next(shoot(s, c, noise = r)) }
        repeat(6) { t.next(shoot(s, c, noise = r)) }
        val back = t.seen().single()
        assertEquals(State.SEEN, back.state)
        assertTrue(off(back, c) < 5f, "back: ${off(back, c)}")
    }

    @Test fun aJumpToAnotherViewHidesItAndItIsFoundAgain() {
        val s = street(3); val other = street(77, withBin = false); val r = Random(7); val t = SceneTracker()
        val c = Cam(545f, 410f)
        t.next(shoot(s, c, noise = r)); val key = t.mark()!!
        t.pin(key, listOf(rectOf(c)))
        repeat(5) { t.next(shoot(s, c, noise = r)) }
        repeat(30) { t.next(shoot(other, Cam(500f, 400f), noise = r)) }
        assertEquals(State.LOST, t.seen().single().state)
        // Back at the first street, from another spot and closer.
        val d = Cam(560f, 440f, 1.15f)
        repeat(12) { t.next(shoot(s, d, light = 12f, noise = r)) }
        val back = t.seen().single()
        assertEquals(State.SEEN, back.state)
        assertTrue(off(back, d) < 5f, "found at ${off(back, d)}")
    }

    @Test fun whatWasTakenAwayIsNotPointedAt() {
        val s = street(4); val gone = street(4, withBin = false); val r = Random(8); val t = SceneTracker()
        val c = Cam(540f, 410f)
        t.next(shoot(s, c, noise = r)); t.pin(t.mark()!!, listOf(rectOf(c)))
        repeat(4) { t.next(shoot(s, c, noise = r)) }
        val then = (1..30).map { t.next(shoot(gone, c, noise = r)).single() }
        println("taken away: " + then.joinToString { "%s %.2f %.0f".format(it.state, it.score, off(it, c)) })
        assertTrue(then.last().state != State.SEEN)
    }

    @Test fun aFastSwingIsFollowedWithTheSensors() {
        val s = street(5); val r = Random(9)
        fun turn(deg: Float): Aim { val a = Math.toRadians(deg.toDouble()).toFloat(); return Aim(floatArrayOf(cos(a), 0f, -sin(a), 0f, 1f, 0f, sin(a), 0f, cos(a)), 1f) }
        // With a focal length of one width, one degree is about 4.2 pixels at the middle.
        fun x(deg: Float) = 540f + 240f * kotlin.math.tan(Math.toRadians(deg.toDouble())).toFloat()
        for (sign in listOf(1f, -1f)) {
            val t = SceneTracker()
            t.next(shoot(s, Cam(540f, 420f), noise = r), turn(0f)); t.pin(t.mark()!!, listOf(rectOf(Cam(540f, 420f))))
            for (i in 1..8) t.next(shoot(s, Cam(x(sign * i * 6f), 420f), noise = r, blur = 24f), turn(sign * i * 6f))
            val far = t.seen().single()
            assertTrue(far.state != State.SEEN && if (sign > 0) far.rect.center.x < 0f else far.rect.center.x > 1f, "swung $sign: $far")
            for (i in 7 downTo 0) t.next(shoot(s, Cam(x(sign * i * 6f), 420f), noise = r, blur = if (i > 0) 24f else 0f), turn(sign * i * 6f))
            repeat(6) { t.next(shoot(s, Cam(540f, 420f), noise = r), turn(0f)) }
            val back = t.seen().single()
            assertEquals(State.SEEN, back.state)
            assertTrue(off(back, Cam(540f, 420f)) < 5f)
        }
    }

    @Test fun theSensorsKnowWhichWayItIs() {
        val still = Aim(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), 1f)
        val b = still.bearing(0.7f, 0.4f, 4f / 3)
        val p = still.place(b, 4f / 3)
        assertTrue(abs(p[0] - 0.7f) < 0.001f && abs(p[1] - 0.4f) < 0.001f)
        // Turned round completely: it is behind, so far outside the picture.
        val behind = Aim(floatArrayOf(-1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f), 1f).place(b, 4f / 3)
        assertTrue(behind[0] !in -1f..2f || behind[1] !in -1f..2f)
    }

    @Test fun itKeepsUpWithTheCamera() {
        val s = street(6); val t = SceneTracker()
        t.next(shoot(s, Cam(540f, 420f))); t.pin(t.mark()!!, listOf(rectOf(Cam(540f, 420f)), Rect(0.1f, 0.1f, 0.2f, 0.2f), Rect(0.6f, 0.7f, 0.2f, 0.1f)))
        val shots = List(60) { shoot(s, Cam(540f + it, 420f)) }
        val from = System.nanoTime()
        shots.forEach { t.next(it) }
        val ms = (System.nanoTime() - from) / 1e6 / shots.size
        println("tracking: %.1f ms a picture".format(ms))
        assertTrue(ms < 40, "$ms ms")
    }
}

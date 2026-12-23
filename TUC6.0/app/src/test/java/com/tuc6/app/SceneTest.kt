package com.tuc6.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.camera.Scene
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.overlay.MarkView
import com.tuc6.app.overlay.MarkView.Sight
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The user's own case: "where is the trash can?", asked of a street through the camera, while the
 * phone goes on moving. The pictures arrive as the camera gives them (lying on their side, in RGBA),
 * and the arrow has to be on the bin in the picture that is shown now, or say which way it is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SceneTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val bin = Rect(1180f, 760f, 110f, 180f)
    private fun street(withBin: Boolean = true): Bitmap {
        val b = Bitmap.createBitmap(2600, 1500, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val p = Paint(); val r = Random(4)
        fun box(x: Float, y: Float, w: Float, h: Float, color: Int) { p.color = color; c.drawRect(x, y, x + w, y + h, p) }
        c.drawColor(Color.rgb(150, 178, 204))
        for (i in 0 until 7) {
            val x = i * 380f - 30f; val top = 180f + r.nextInt(220)
            box(x, top, 360f, 800f - top, Color.rgb(120 + r.nextInt(90), 100 + r.nextInt(80), 80 + r.nextInt(80)))
            for (wy in 0 until 3) for (wx in 0 until 3) if (top + 60 + wy * 130 < 640) box(x + 30 + wx * 110, top + 50 + wy * 130, 64f + r.nextInt(18), 74f, Color.rgb(40 + r.nextInt(50), 50 + r.nextInt(50), 60 + r.nextInt(70)))
            box(x + 40 + r.nextInt(180), 600f, 90f, 200f, Color.rgb(80 + r.nextInt(80), 50, 40))
        }
        box(0f, 800f, 2600f, 180f, Color.rgb(150, 146, 138)); box(0f, 980f, 2600f, 520f, Color.rgb(72, 74, 78))
        repeat(700) { val g = 90 + r.nextInt(90); box(r.nextInt(2600).toFloat(), 800f + r.nextInt(180), 8f + r.nextInt(50), 4f + r.nextInt(10), Color.rgb(g, g, g - 8)) }
        repeat(500) { val g = 50 + r.nextInt(70); box(r.nextInt(2600).toFloat(), 980f + r.nextInt(520), 10f + r.nextInt(60), 3f + r.nextInt(8), Color.rgb(g, g, g + 4)) }
        for (x in listOf(300f, 820f, 1560f, 2100f)) box(x, 420f, 14f, 520f, Color.rgb(50, 52, 56))
        box(1360f, 700f, 150f, 230f, Color.rgb(170, 130, 84)); for (i in 0 until 5) box(1366f, 712f + i * 44, 138f, 8f, Color.rgb(96, 70, 44)) // the wooden frame it used to jump to
        if (withBin) {
            box(bin.x, bin.y + 24, bin.w, bin.h - 40, Color.rgb(24, 118, 62)); box(bin.x - 10, bin.y, bin.w + 20, 26f, Color.rgb(16, 84, 46))
            box(bin.x + 34, bin.y + 66, 42f, 42f, Color.rgb(226, 236, 228)); for (k in listOf(8f, 78f)) box(bin.x + k, bin.y + bin.h - 24, 24f, 24f, Color.rgb(18, 18, 20))
        }
        return b
    }

    private val w = 480; private val h = 640 // upright
    private data class Cam(val x: Float, val y: Float, val zoom: Float = 0.8f)
    private fun view(s: Bitmap, c: Cam): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
        Canvas(out).drawBitmap(s, Matrix().apply { postTranslate(-c.x, -c.y); postScale(c.zoom, c.zoom); postTranslate(w / 2f, h / 2f) }, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    private fun truth(c: Cam) = Rect((bin.x - c.x) * c.zoom + w / 2f, (bin.y - c.y) * c.zoom + h / 2f, bin.w * c.zoom, bin.h * c.zoom)

    private var marks: List<PlacedMark> = emptyList(); private var sights: List<Sight> = emptyList()
    private val scene = Scene { m, s -> marks = m; sights = s }
    private var clock = 0L
    /** One picture of the camera: lying, as the sensor gives it, to be turned by 90 degrees. */
    private fun feed(s: Bitmap, c: Cam): Bitmap {
        val up = view(s, c)
        val lying = Bitmap.createBitmap(up, 0, 0, w, h, Matrix().apply { postRotate(-90f) }, false)
        val px = ByteArray(lying.byteCount).also { lying.copyPixelsToBuffer(ByteBuffer.wrap(it)) }
        clock += 66
        scene.picture(px, lying.rowBytes, lying.width, lying.height, 90, null, clock) { up }
        return up
    }
    private fun off(c: Cam) = truth(c).let { t -> hypot(marks[0].rect.center.x - t.center.x, marks[0].rect.center.y - t.center.y) }

    @Test fun theArrowStaysOnTheTrashCan() = runBlocking {
        val s = street(); val empty = street(withBin = false)
        val asked = Cam(1240f, 830f)
        val wait = async(Dispatchers.Default) { scene.shot() }
        var c = asked
        val end = System.currentTimeMillis() + 5_000
        while (!wait.isCompleted) { check(System.currentTimeMillis() < end); feed(s, asked); Thread.sleep(5) }
        val shot = wait.await()!!
        assertEquals(w to h, scene.width to scene.height)
        // The answer takes a second and a half; the hand does not wait for it.
        for (i in 1..22) { c = Cam(1240f - i * 5f, 830f + 20f * sin(i * 0.3f), 0.8f + i * 0.004f); feed(s, c) }
        scene.show(listOf(PlacedMark(MarkShape.ARROW, truth(asked), "Trash can", Certainty.CONFIRMED)), shot)
        scene.done(shot)
        val shots = ArrayList<Pair<Bitmap, String>>()
        fun keep(b: Bitmap, head: String, text: String) { shots += drawn(b) to "$head\n$text" }
        var last = feed(s, c)
        assertEquals(Sight.SEEN, sights.single()); assertTrue("${off(c)}", off(c) < 8f)
        keep(last, "TUC ▸ 1 TARGET", "Ayan po ang basurahan, sa kaliwa ng kahoy na frame.")
        for (i in 1..40) { c = Cam(1130f + i * 5.5f, 830f - 40f * sin(i * 0.12f), 0.888f + 0.01f * i); last = feed(s, c); assertEquals("picture $i", Sight.SEEN, sights.single()); assertTrue("picture $i: ${off(c)}", off(c) < 10f) }
        keep(last, "TUC ▸ 1 TARGET", "Gumalaw ang camera; nasa basurahan pa rin ang arrow.")
        // Turned away: the arrow does not slide onto something else; it says which way to turn.
        for (i in 1..34) { c = Cam(1350f + i * 17f, 830f, 1.288f); last = feed(s, c) }
        assertEquals(Sight.AWAY, sights.single())
        keep(last, "TUC ▸ OUT OF SIGHT", ctx.tuc.phrase("Turn the camera the way the arrow points."))
        for (i in 1..34) { c = Cam(1928f - i * 17f, 830f, 1.288f); last = feed(s, c) }
        assertEquals(Sight.SEEN, sights.single()); assertTrue("back: ${off(c)}", off(c) < 10f)
        // Taken away: nothing is pointed at.
        for (i in 1..20) feed(empty, c)
        assertEquals(Sight.LOST, sights.single())
        save(shots)
    }

    /** What the user sees: the picture filling the screen, with the marks and the caption over it. */
    private fun drawn(b: Bitmap): Bitmap {
        val sw = 411 * 3; val sh = 891 * 3
        val out = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888); val c = Canvas(out)
        val k = maxOf(sw / w.toFloat(), sh / h.toFloat())
        val map = MarkView.Mapping(k, (sw - w * k) / 2f, (sh - h * k) / 2f)
        c.drawBitmap(b, Matrix().apply { postScale(k, k); postTranslate(map.dx, map.dy) }, Paint(Paint.FILTER_BITMAP_FLAG))
        val v = MarkView(ctx).apply { free = Rect(0f, 420f, sw.toFloat(), sh - 700f); lifetimeMs = 60_000; show(marks, map); update(marks, map, sights) }
        Thread.sleep(1300)
        draw(v, c, sw, sh)
        return out
    }
    private fun draw(v: View, c: Canvas, vw: Int, vh: Int) { v.measure(View.MeasureSpec.makeMeasureSpec(vw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(vh, View.MeasureSpec.EXACTLY)); v.layout(0, 0, vw, vh); v.draw(c) }

    private fun save(shots: List<Pair<Bitmap, String>>) {
        val sw = 411 * 3; val sh = 891 * 3; val gap = 40
        val all = Bitmap.createBitmap(shots.size * (sw + gap) + gap, sh + 2 * gap, Bitmap.Config.ARGB_8888); val c = Canvas(all)
        c.drawColor(Color.rgb(6, 12, 18))
        shots.forEachIndexed { i, (b, t) ->
            c.save(); c.translate((gap + i * (sw + gap)).toFloat(), gap.toFloat()); c.drawBitmap(b, 0f, 0f, null)
            val label = Hud.label(HudTextView(ctx), sizeSp = 15f).apply { setPadding(48, 36, 48, 36); background = Hud.PanelDrawable(ctx); text = t }
            c.translate(36f, 110f); draw(label, c, sw - 72, 290); c.restore()
        }
        val half = Bitmap.createScaledBitmap(all, all.width / 2, all.height / 2, true)
        File(File(System.getenv("HUD_PREVIEW_DIR") ?: "build/hud-preview").apply { mkdirs() }, "hud-follow.png").outputStream().use { half.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

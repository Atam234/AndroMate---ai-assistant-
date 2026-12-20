package com.tuc6.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.overlay.AgentBar
import com.tuc6.app.overlay.Bubble
import com.tuc6.app.overlay.ChatPanel
import com.tuc6.app.overlay.MarkView
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real HUD views (marks, orb, chat) over a stand-in settings screen into PNGs, so the
 * look can be checked without a phone. Output: build/hud-preview/ (or HUD_PREVIEW_DIR).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class HudPreviewTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val out = File(System.getenv("HUD_PREVIEW_DIR") ?: "build/hud-preview").apply { mkdirs() }
    private val w = (411 * 3)
    private val h = (891 * 3)

    @Test fun marksOverSettings() {
        val shot = screen()
        val c = Canvas(shot)
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(
                listOf(
                    PlacedMark(MarkShape.ARROW, Rect(920f, 2510f, 180f, 70f), "I-on ang Bluetooth dito", Certainty.CONFIRMED),
                    PlacedMark(MarkShape.BOX, Rect(40f, 645f, 1150f, 200f), "Connected devices: dito ipe-pair ang earbuds", Certainty.CONFIRMED),
                    PlacedMark(MarkShape.CIRCLE, Rect(1080f, 205f, 90f, 90f), "Search settings", Certainty.APPROXIMATE),
                ),
            )
        }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val bubble = Bubble(ctx, ctx.getSystemService(WindowManager::class.java), {}, {}).apply { unread = true }
        c.save(); c.translate(w - 132f + 33f, h * 0.42f); render(bubble.preview, c, 132, 132); c.restore()
        save(shot, "hud-marks.png")
    }

    @Test fun chatOpen() {
        val shot = screen()
        val c = Canvas(shot)
        val chat = ChatPanel(ctx, ctx.getSystemService(WindowManager::class.java), object : ChatPanel.Actions {
            override fun onSend(text: String, teach: Boolean) {}
            override fun onMic() {}
            override fun onLive() {}
            override fun onReplay(index: Int) {}
            override fun onMinimize() {}
        })
        chat.add(ChatPanel.Who.USER, "Saan ko ipe-pair ang earbuds ko?")
        chat.add(ChatPanel.Who.TUC, "Buksan ang Bluetooth, tapos i-tap ang \"Pair new device\".\n\n↗ i-tap para ituro ulit")
        chat.add(ChatPanel.Who.SYSTEM, "HAKBANG 1/3 ▸ Buksan ang Bluetooth")
        val ph = (h * 0.52f).toInt()
        c.save(); c.translate(0f, (h - ph).toFloat()); render(chat.view, c, w, ph); c.restore()
        save(shot, "hud-chat.png")
    }

    @Test fun agentWorkingAndAsking() {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val shot = screen()
        val c = Canvas(shot)
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(listOf(PlacedMark(MarkShape.ARROW, Rect(920f, 2510f, 180f, 70f), "", Certainty.CONFIRMED)))
        }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val bar = AgentBar(ctx, wm) {}.apply { step("JARVIS ▸ HAKBANG 3", "Ino-on ang Bluetooth") }
        c.save(); c.translate(0f, 102f); renderWrap(bar.view, c); c.restore()
        val bubble = Bubble(ctx, wm, {}, {}).apply { state = Bubble.State.ACTING }
        c.save(); c.translate(w - 132f + 33f, h * 0.42f); render(bubble.preview, c, 132, 132); c.restore()
        save(shot, "hud-agent.png")

        val ask = screen()
        val c2 = Canvas(ask)
        val bar2 = AgentBar(ctx, wm) {}.apply { ask("⚠ KUMPIRMAHIN", "Gagawin ko: i-tap ang \"Send\"\nIpapadala ang \"Pauwi na ako\" kay Mama") {} }
        c2.save(); c2.translate(0f, 102f); renderWrap(bar2.view, c2); c2.restore()
        save(ask, "hud-agent-confirm.png")
    }

    private fun renderWrap(v: View, c: Canvas) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        v.layout(0, 0, w, v.measuredHeight)
        v.draw(c)
    }

    private fun render(v: View, c: Canvas, vw: Int, vh: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(vw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(vh, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, vw, vh)
        v.draw(c)
    }

    /** A plain light settings list, standing in for any app. */
    private fun screen(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(246, 247, 250))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(30, 30, 36); p.textSize = 84f; c.drawText("Settings", 60f, 270f, p)
        p.color = Color.rgb(90, 90, 100); p.style = Paint.Style.STROKE; p.strokeWidth = 8f
        c.drawCircle(1120f, 245f, 30f, p); c.drawLine(1142f, 267f, 1165f, 290f, p); p.style = Paint.Style.FILL
        val rows = listOf("Network & internet" to "Wi-Fi, mobile, hotspot", "Connected devices" to "Bluetooth, pairing", "Apps" to "Recent apps, default apps",
            "Notifications" to "History, conversations", "Battery" to "82%", "Storage" to "54% used", "Sound & vibration" to "Volume, haptics", "Display" to "Dark theme, font size")
        rows.forEachIndexed { i, (t, sub) ->
            val y = 440f + i * 230f
            p.color = Color.rgb(214, 226, 255); c.drawCircle(130f, y + 60f, 50f, p)
            p.color = Color.rgb(30, 30, 36); p.textSize = 54f; c.drawText(t, 230f, y + 50f, p)
            p.color = Color.rgb(110, 110, 120); p.textSize = 40f; c.drawText(sub, 230f, y + 110f, p)
        }
        val bt = 440f + 1 * 230f + 360f
        p.color = Color.rgb(30, 30, 36); p.textSize = 54f
        c.drawText("Bluetooth", 230f, 2560f, p)
        p.color = Color.rgb(66, 110, 230); c.drawRoundRect(920f, 2510f, 1100f, 2580f, 35f, 35f, p)
        if (bt < 0) error("unreachable")
        return b
    }

    private fun save(b: Bitmap, name: String) {
        File(out, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("HUD preview: ${File(out, name).absolutePath}")
    }
}

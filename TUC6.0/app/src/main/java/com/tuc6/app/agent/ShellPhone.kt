package com.tuc6.app.agent

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioManager
import com.tuc6.app.tuc
import com.tuc6.app.util.Images
import com.tuc6.app.vision.OnDeviceEyes
import com.tuc6.core.agent.AgentAction
import com.tuc6.core.agent.AgentEvent
import com.tuc6.core.agent.AgentPhone
import com.tuc6.core.agent.AgentStep
import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Target
import com.tuc6.core.agent.UiDump
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import com.tuc6.core.vision.ImageBudget
import kotlinx.coroutines.runBlocking

/**
 * The agent's eyes and hands with Shizuku or root alone, no Accessibility: `screencap` for the
 * picture, `uiautomator dump` for the named controls, `input` for taps, swipes, keys and text, and
 * the fixed switch templates for settings. Slower than Accessibility (a dump takes a second or
 * two) but it works when Accessibility is off. Call from the agent's background thread.
 */
class ShellPhone(
    private val ctx: Context,
    private val ask: (AgentStep, String) -> Boolean,
    private val progress: (AgentEvent) -> Unit,
) : AgentPhone {
    private val eyes by lazy { OnDeviceEyes() }
    /** Frame pixels per screen pixel, from the last look. */
    private var k = 1f
    private var last: Frame? = null

    override val abilities: String
        get() = "Working through ${Privileged.via().label}: tap, type (plain letters only), scroll, keys, open_app and every setting act directly."

    override fun look(): Frame {
        val png = Privileged.bytes(ShellCommands.SCREENSHOT_PNG, 10_000)
        val shot = BitmapFactory.decodeByteArray(png, 0, png.size) ?: error("the screenshot came back empty")
        val (nodes, pkg) = dump()
        val (fw, fh) = ImageBudget.sizeFor(ctx.tuc.settings.brain.kind, shot.width, shot.height, false)
        k = fw / shot.width.toFloat()
        val small = Images.scaled(shot, fw, fh)
        val scaled = nodes.map { it.copy(bounds = it.bounds.scaled(k)) }
        // Apps that draw their own UI expose few names: read the pixels too.
        val ocr = if (scaled.size > 8) emptyList() else runCatching { runBlocking { eyes.read(small, 1000) } }.getOrDefault(emptyList())
        return Frame(FrameSource.SCREEN, fw, fh, Images.jpeg(small, 82), scaled + ocr, pkg).also { last = it }
    }

    override fun glance(): Frame {
        val l = last ?: return look()
        val (nodes, pkg) = dump()
        return Frame(FrameSource.SCREEN, l.width, l.height, null, nodes.map { it.copy(bounds = it.bounds.scaled(k)) }, pkg)
    }

    private fun dump() = UiDump.parse(Privileged.run(ShellCommands.UI_DUMP, 12_000).second, ctx.packageName)

    override fun perform(action: AgentAction, frame: Frame): String {
        val result = when (action) {
            is AgentAction.Tap -> shell(ShellCommands.tap(point(action.target, frame)))
            is AgentAction.LongPress -> shell(ShellCommands.longPress(point(action.target, frame)))
            is AgentAction.Type -> type(action, frame)
            is AgentAction.Scroll -> scroll(action.direction)
            AgentAction.Back -> shell(ShellCommands.key(ShellCommands.KEY_BACK))
            AgentAction.Home -> shell(ShellCommands.key(ShellCommands.KEY_HOME))
            AgentAction.Recents -> shell(ShellCommands.key(ShellCommands.KEY_RECENTS))
            AgentAction.Notifications -> shell(ShellCommands.NOTIFICATIONS)
            is AgentAction.OpenApp -> Apps.find(ctx, action.name)?.let { shell(ShellCommands.launch(it.pkg)); "opened ${it.label}" }
                ?: "no installed app is called \"${action.name}\"; installed apps include: " + Apps.list(ctx).map { it.label }.sorted().take(60).joinToString(", ")
            is AgentAction.OpenUrl -> ShellCommands.view(action.url)?.let { shell(it); "opened ${action.url}" } ?: "that link cannot be opened (http or https only)"
            is AgentAction.Setting -> when (val r = Switches.set(ctx, action.toggle, action.on)) {
                is Switches.Result.Done -> "${action.toggle.name.lowercase()} is now ${if (action.on) "on" else "off"}"
                is Switches.Result.Screen -> { r.screen.action?.let { shell(ShellCommands.startAction(it)) }; "opened its settings screen; tap the switch" }
            }
            is AgentAction.Brightness -> if (Switches.brightness(ctx, action.percent)) "brightness set to ${action.percent}%" else "could not set the brightness"
            is AgentAction.Volume -> volume(action.percent)
            is AgentAction.Wait -> { Thread.sleep(action.seconds * 1000L); "waited" }
            AgentAction.Done, AgentAction.Ask, AgentAction.Look, is AgentAction.Point -> "ok"
        }
        // No tree to watch here: give the screen a moment, longer when something opens.
        val opens = action is AgentAction.OpenApp || action is AgentAction.OpenUrl || action is AgentAction.Setting
        if (action !is AgentAction.Wait && action !is AgentAction.Done) Thread.sleep(if (opens) 1600 else 700)
        return result
    }

    override fun confirm(step: AgentStep, reason: String) = ask(step, reason)
    override fun report(event: AgentEvent) = progress(event)

    private fun shell(cmd: String): String {
        val (code, out) = Privileged.run(cmd)
        check(code == 0) { out.ifBlank { "the phone refused" }.take(200) }
        return "ok"
    }

    private fun point(t: Target, frame: Frame): Pt {
        val p = t.resolve(frame) ?: throw IllegalArgumentException("no element #${(t as? Target.Element)?.id} on this screen")
        return Pt(p.x / k, p.y / k)
    }

    private fun type(a: AgentAction.Type, frame: Frame): String {
        val cmd = ShellCommands.text(a.text) ?: return "this text has letters the shell cannot type (only plain letters, numbers and symbols); write it without accents or emoji"
        a.target?.let { shell(ShellCommands.tap(point(it, frame))); Thread.sleep(450) }
        shell(cmd)
        if (a.enter) { Thread.sleep(150); shell(ShellCommands.key(ShellCommands.KEY_ENTER)) }
        return "typed"
    }

    private fun scroll(d: Direction): String {
        val m = ctx.resources.displayMetrics
        val w = m.widthPixels.toFloat(); val h = m.heightPixels.toFloat()
        val (from, to) = when (d) {
            Direction.DOWN -> Pt(w / 2, h * 0.72f) to Pt(w / 2, h * 0.30f)
            Direction.UP -> Pt(w / 2, h * 0.30f) to Pt(w / 2, h * 0.72f)
            Direction.RIGHT -> Pt(w * 0.85f, h / 2) to Pt(w * 0.15f, h / 2)
            Direction.LEFT -> Pt(w * 0.15f, h / 2) to Pt(w * 0.85f, h / 2)
        }
        return shell(ShellCommands.swipe(from, to))
    }

    private fun volume(percent: Int): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent + 50) / 100, AudioManager.FLAG_SHOW_UI)
        return "media volume set to $percent%"
    }

    private fun Rect.scaled(f: Float) = Rect(x * f, y * f, w * f, h * f)
}

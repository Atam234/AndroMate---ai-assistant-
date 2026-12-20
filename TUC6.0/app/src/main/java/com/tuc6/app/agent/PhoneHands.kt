package com.tuc6.app.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect as ARect
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.tuc6.core.agent.AgentAction
import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Target
import com.tuc6.core.agent.Toggle
import com.tuc6.core.model.Frame
import com.tuc6.core.model.Pt
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The agent's fingers. Taps, typing, scrolling and the system keys go through Accessibility,
 * which every phone has; Shizuku adds the switches (Wi-Fi, Bluetooth, data...) and brightness.
 * Without Shizuku those open the right settings panel and the agent taps the switch itself.
 *
 * [k] is the frame's scale from screen pixels (frame = screen * k). Call off the main thread.
 */
class PhoneHands(private val service: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())

    fun perform(a: AgentAction, frame: Frame, k: Float): String = when (a) {
        is AgentAction.Tap -> point(a.target, frame, k).let { tap(it, 60); "ok" }
        is AgentAction.LongPress -> point(a.target, frame, k).let { tap(it, 800); "ok" }
        is AgentAction.Type -> type(a, frame, k)
        is AgentAction.Scroll -> scroll(a.direction)
        AgentAction.Back -> global(AccessibilityService.GLOBAL_ACTION_BACK)
        AgentAction.Home -> global(AccessibilityService.GLOBAL_ACTION_HOME)
        AgentAction.Recents -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
        AgentAction.Notifications -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        is AgentAction.OpenApp -> openApp(a.name)
        is AgentAction.OpenUrl -> start(Intent(Intent.ACTION_VIEW, Uri.parse(a.url))).let { "opened ${a.url}" }
        is AgentAction.Setting -> setting(a.toggle, a.on)
        is AgentAction.Brightness -> brightness(a.percent)
        is AgentAction.Volume -> volume(a.percent)
        is AgentAction.Wait -> { Thread.sleep(a.seconds * 1000L); "waited" }
        AgentAction.Done, AgentAction.Ask, is AgentAction.Point -> "ok"
    }

    // ---- touch --------------------------------------------------------------------------------

    /** The target in screen pixels. */
    private fun point(t: Target, frame: Frame, k: Float): Pt {
        val p = t.resolve(frame) ?: throw IllegalArgumentException("no element #${(t as Target.Element).id} on this screen")
        return Pt(p.x / k, p.y / k)
    }

    private fun tap(p: Pt, ms: Long) {
        val path = Path().apply { moveTo(p.x, p.y) }
        gesture(GestureDescription.StrokeDescription(path, 0, ms))
    }

    private fun scroll(d: Direction): String {
        val m = service.resources.displayMetrics
        val w = m.widthPixels.toFloat(); val h = m.heightPixels.toFloat()
        // DOWN means "show what is below": the finger moves up.
        val (from, to) = when (d) {
            Direction.DOWN -> Pt(w / 2, h * 0.72f) to Pt(w / 2, h * 0.30f)
            Direction.UP -> Pt(w / 2, h * 0.30f) to Pt(w / 2, h * 0.72f)
            Direction.RIGHT -> Pt(w * 0.85f, h / 2) to Pt(w * 0.15f, h / 2)
            Direction.LEFT -> Pt(w * 0.15f, h / 2) to Pt(w * 0.85f, h / 2)
        }
        val path = Path().apply { moveTo(from.x, from.y); lineTo(to.x, to.y) }
        gesture(GestureDescription.StrokeDescription(path, 0, 350))
        return "ok"
    }

    private fun gesture(stroke: GestureDescription.StrokeDescription) {
        val done = CountDownLatch(1)
        var ok = false
        main.post {
            val sent = service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { ok = true; done.countDown() }
                override fun onCancelled(g: GestureDescription?) { done.countDown() }
            }, null)
            if (!sent) done.countDown()
        }
        done.await(3, TimeUnit.SECONDS)
        check(ok) { "the touch was cancelled" }
    }

    private fun global(action: Int): String { check(service.performGlobalAction(action)) { "the phone refused" }; return "ok" }

    // ---- typing -------------------------------------------------------------------------------

    private fun type(a: AgentAction.Type, frame: Frame, k: Float): String {
        val field = a.target?.let { t ->
            val p = point(t, frame, k)
            editableAt(p) ?: run { tap(p, 60); Thread.sleep(400); focused() }
        } ?: focused() ?: throw IllegalStateException("no text field is selected")
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text) }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "the field did not take the text" }
        if (a.enter) {
            Thread.sleep(150)
            val ime = field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            if (!ime && ShizukuShell.ready()) ShizukuShell.run(ShellCommands.key(ShellCommands.KEY_ENTER))
            else if (!ime) return "typed, but could not press enter; tap the search or send button"
        }
        return "typed"
    }

    private fun focused(): AccessibilityNodeInfo? = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    /** The smallest editable node under [p]. */
    private fun editableAt(p: Pt): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        fun walk(n: AccessibilityNodeInfo) {
            val r = ARect().also(n::getBoundsInScreen)
            if (!r.contains(p.x.toInt(), p.y.toInt())) return
            if (n.isEditable && r.width().toLong() * r.height() < bestArea) { best = n; bestArea = r.width().toLong() * r.height() }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        service.windows.mapNotNull { it.root }.forEach(::walk)
        return best
    }

    // ---- apps ---------------------------------------------------------------------------------

    private fun openApp(name: String): String {
        val pm = service.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val n = name.lowercase().trim()
        val hit = apps.firstOrNull { it.first.lowercase() == n || it.second == n }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(n) }
            ?: apps.firstOrNull { it.first.lowercase().contains(n) || n.contains(it.first.lowercase()) }
            ?: return "no installed app is called \"$name\"; installed apps include: " + apps.map { it.first }.sorted().take(60).joinToString(", ")
        val intent = pm.getLaunchIntentForPackage(hit.second) ?: return "\"${hit.first}\" cannot be opened"
        start(intent)
        Thread.sleep(900)
        return "opened ${hit.first}"
    }

    private fun start(i: Intent) = service.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    // ---- switches -----------------------------------------------------------------------------

    private fun setting(t: Toggle, on: Boolean): String {
        if (ShizukuShell.ready()) {
            val (code, out) = ShizukuShell.run(ShellCommands.setting(t, on))
            if (code == 0) return "${t.name.lowercase()} is now ${if (on) "on" else "off"}"
            // Some switches need more than the shell may do on this phone: fall through to the panel.
            if (out.isNotBlank()) android.util.Log.w("TUC", "shizuku ${t.name}: $out")
        }
        if (t == Toggle.ROTATION && Settings.System.canWrite(service)) {
            Settings.System.putInt(service.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0)
            return "rotation is now ${if (on) "on" else "off"}"
        }
        val panel = when (t) {
            Toggle.WIFI -> Settings.Panel.ACTION_WIFI
            Toggle.MOBILE_DATA -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            Toggle.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            Toggle.AIRPLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            Toggle.DND -> "android.settings.ZEN_MODE_SETTINGS"
            Toggle.ROTATION -> Settings.ACTION_DISPLAY_SETTINGS
            Toggle.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        }
        start(Intent(panel))
        Thread.sleep(900)
        return "Shizuku is off, so I opened the ${t.name.lowercase()} settings instead; now tap its switch on this screen"
    }

    private fun brightness(percent: Int): String {
        if (ShizukuShell.ready() && ShizukuShell.run(ShellCommands.brightness(percent)).first == 0) return "brightness set to $percent%"
        if (Settings.System.canWrite(service)) {
            Settings.System.putInt(service.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(service.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (percent * 255 + 50) / 100)
            return "brightness set to $percent%"
        }
        start(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        Thread.sleep(900)
        return "opened display settings; drag the brightness slider"
    }

    private fun volume(percent: Int): String {
        val am = service.getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent + 50) / 100, AudioManager.FLAG_SHOW_UI)
        return "media volume set to $percent%"
    }
}

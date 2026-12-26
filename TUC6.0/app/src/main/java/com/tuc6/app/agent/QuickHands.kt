package com.tuc6.app.agent

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.content.ComponentName
import com.tuc6.app.tuc
import com.tuc6.app.notify.TucNotifications
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.ContactMatch
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.QuickCommand.Change
import com.tuc6.core.agent.QuickCommand.GlobalAction
import com.tuc6.core.agent.QuickCommand.MediaKey
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Does a [QuickCommand] straight away with Android's own APIs: no screenshot and no AI. This is
 * AndroMate's action runner (termux-torch, termux-volume, termux-media-player, termux-battery-status,
 * termux-telephony-call, termux-sms-send...) as plain Android calls. Call off the main thread.
 */
class QuickHands(private val ctx: Context, private val service: () -> AccessibilityService?) {
    sealed class Outcome {
        /** Done; [say] tells the user what happened. */
        data class Done(val say: String) : Outcome()
        /** Needs a yes first (a call); [go] does it and returns what to say. */
        data class Confirm(val question: String, val go: () -> String) : Outcome()
        /** Not something to do directly here: let the agent do it. */
        data object Agent : Outcome()
    }

    /** The agent can take over (Accessibility on, or the shell to work through). */
    private val agentCan: Boolean get() = service() != null || Privileged.ready()

    fun run(c: QuickCommand): Outcome = when (c) {
        is QuickCommand.Torch -> Outcome.Done(torch(c.on))
        is QuickCommand.Volume -> Outcome.Done(volume(c))
        is QuickCommand.Media -> Outcome.Done(media(c.key))
        is QuickCommand.Brightness -> Outcome.Done(brightness(c))
        // Shizuku or root flips it at once; otherwise its settings screen needs a tap: the agent's work.
        is QuickCommand.Switch -> when (val r = Switches.set(ctx, c.toggle, c.on)) {
            is Switches.Result.Done -> Outcome.Done(r.say)
            is Switches.Result.Screen -> if (agentCan) Outcome.Agent else Outcome.Done(start(r.screen, "I opened the ${Switches.name(c.toggle)} settings; tap the switch. (With Shizuku, I flip it myself.)"))
        }
        is QuickCommand.Global -> Outcome.Done(global(c.action))
        is QuickCommand.OpenApp -> Apps.find(ctx, c.name)?.let { app ->
            val i = ctx.packageManager.getLaunchIntentForPackage(app.pkg)
            if (i != null && service() == null && Privileged.tryRun(ShellCommands.launch(app.pkg))) Outcome.Done("Opened ${app.label}.")
            else if (i != null) Outcome.Done(start(i, "Opened ${app.label}."))
            else null
        } ?: if (agentCan) Outcome.Agent else Outcome.Done("There is no \"${c.name}\" app on this phone.")
        is QuickCommand.Mine -> Outcome.Done(kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { ctx.tuc.jarvis.own(c) })
        is QuickCommand.ForceStop -> forceStop(c.app)
        QuickCommand.CloseAll -> closeAll()
        QuickCommand.ClearCache -> Outcome.Done(clearCache())
        is QuickCommand.Power -> power(c.restart)
        is QuickCommand.Notifications -> Outcome.Done(if (c.clear) clearNotifications() else readNotifications())
        QuickCommand.Battery -> Outcome.Done(battery())
        QuickCommand.Time -> Outcome.Done(time())
        QuickCommand.Date -> Outcome.Done("Today is " + SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Calendar.getInstance().time) + ".")
        is QuickCommand.Alarm -> Outcome.Done(alarm(c))
        is QuickCommand.Timer -> Outcome.Done(timer(c.seconds))
        is QuickCommand.Call -> call(c.who)
        is QuickCommand.Text -> Outcome.Done(text(c.who, c.body))
        is QuickCommand.WhatsApp -> Outcome.Done(whatsapp(c.who, c.body))
        is QuickCommand.YouTube -> Outcome.Done(youtube(c.query))
        is QuickCommand.WebSearch -> Outcome.Done(webSearch(c.query))
        is QuickCommand.OpenSite -> Outcome.Done(openSite(c.url))
        is QuickCommand.Navigate -> Outcome.Done(navigate(c.place))
        // Only for a caller that cannot scroll or stop itself.
        is QuickCommand.Scroll -> Outcome.Done(Scroller.tell(c.motion, ctx.tuc.scroller.go(c.motion)).ifBlank { "Scrolled ${c.motion.direction.name.lowercase()}." })
        QuickCommand.Stop -> Outcome.Done(if (ctx.tuc.scroller.stop() == null) "Nothing is running." else "Stopped.")
        QuickCommand.Photo -> Outcome.Done(start(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Opened the camera."))
    }

    /** A website in the browser; an app that goes by that very name ("Booking.com") first. */
    private fun openSite(url: String): String {
        val host = com.tuc6.core.web.Address.host(url)
        val own = Apps.list(ctx).firstOrNull { it.label.equals(host, ignoreCase = true) }?.let { ctx.packageManager.getLaunchIntentForPackage(it.pkg) }
        return start(own ?: Intent(Intent.ACTION_VIEW, Uri.parse(url)), "Opened $host.")
    }

    // ---- the whole system, through Shizuku or root ------------------------------------------------

    private fun forceStop(name: String): Outcome {
        val app = Apps.find(ctx, name) ?: return if (agentCan) Outcome.Agent else Outcome.Done("There is no \"$name\" app.")
        if (Apps.protectedPkg(ctx, app.pkg)) return Outcome.Done("I will not close ${app.label}: the phone needs it.")
        if (Privileged.tryRun(ShellCommands.forceStop(app.pkg))) return Outcome.Done("Closed ${app.label}.")
        // No shell: the app's info page has the Force stop button.
        return Outcome.Done(start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")),
            "I opened the app info for ${app.label}; tap Force stop. (With Shizuku, I close it at once.)"))
    }

    private fun closeAll(): Outcome {
        if (Privileged.tryRun(ShellCommands.CLOSE_ALL)) return Outcome.Done("Closed the background apps.")
        val s = service() ?: return Outcome.Done("Closing every app at once needs Shizuku or root.")
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        return Outcome.Done("Here are the open apps; tap \"Clear all\". (With Shizuku, I close them at once.)")
    }

    private fun clearCache(): String {
        if (!Privileged.ready()) return start(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), "I opened Storage; the cache can be cleared there. (With Shizuku, I clear it at once.)")
        val before = freeBytes()
        val ok = runCatching { Privileged.run(ShellCommands.CLEAR_CACHE, 60_000).first == 0 }.getOrDefault(false)
        if (!ok) return "The phone did not allow clearing the cache."
        val gained = (freeBytes() - before).coerceAtLeast(0)
        return "Cleared the app caches: ${"%.1f".format(gained / 1e9)} GB freed."
    }

    private fun freeBytes() = android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes

    private fun power(restart: Boolean): Outcome {
        val what = if (restart) "restart" else "power off"
        return Outcome.Confirm("Really $what the phone?") {
            if (Privileged.tryRun(if (restart) ShellCommands.REBOOT else ShellCommands.SHUTDOWN)) "OK, the phone is ${if (restart) "restarting" else "powering off"}."
            else if (service()?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG) == true) "Here is the power menu; tap ${if (restart) "Restart" else "Power off"}."
            else "This needs Shizuku, root or TUC on in Accessibility."
        }
    }

    private fun notifications(): TucNotifications? {
        TucNotifications.instance?.let { return it }
        // Shizuku or root can allow it at once; Android binds the reader a moment later.
        if (Privileged.tryRun(ShellCommands.allowNotificationListener(ComponentName(ctx, TucNotifications::class.java).flattenToString()))) {
            repeat(30) { TucNotifications.instance?.let { return it }; Thread.sleep(100) }
        }
        return null
    }

    private fun readNotifications(): String {
        val n = notifications() ?: return start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
            "First allow TUC to read notifications: pick TUC6.0 and turn it on. (With Shizuku, I turn it on myself.)")
        val list = n.latest(6)
        if (list.isEmpty()) return "No new notifications."
        return "${list.size} notification${if (list.size == 1) "" else "s"}:\n" + list.mapIndexed { i, it ->
            "${i + 1}. ${it.app}: ${it.title}" + if (it.text.isNotBlank() && it.text != it.title) " — ${it.text}" else ""
        }.joinToString("\n")
    }

    private fun clearNotifications(): String {
        val n = notifications() ?: return start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), "First allow TUC to read notifications: pick TUC6.0 and turn it on.")
        n.clearAll()
        return "Cleared the notifications."
    }

    // ---- the phone's own things ---------------------------------------------------------------

    private fun torch(on: Boolean): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { id ->
            val ch = cm.getCameraCharacteristics(id)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return "This phone has no flashlight."
        return runCatching { cm.setTorchMode(id, on); if (on) "Flashlight on." else "Flashlight off." }
            .getOrElse { "I could not turn the flashlight ${if (on) "on" else "off"} (the camera may be using it)." }
    }

    private fun volume(c: QuickCommand.Volume): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val s = AudioManager.STREAM_MUSIC
        when (c.change) {
            Change.UP -> repeat(2) { am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            Change.DOWN -> repeat(2) { am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
            Change.MUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            Change.UNMUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            Change.SET -> am.setStreamVolume(s, (am.getStreamMaxVolume(s) * c.percent + 50) / 100, AudioManager.FLAG_SHOW_UI)
        }
        if (c.change == Change.MUTE) return "Muted."
        val pct = am.getStreamVolume(s) * 100 / am.getStreamMaxVolume(s).coerceAtLeast(1)
        return "Volume: $pct%."
    }

    private fun media(key: MediaKey): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val code = when (key) {
            MediaKey.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaKey.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaKey.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaKey.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return when (key) { MediaKey.PLAY -> "▶ Playing."; MediaKey.PAUSE -> "❚❚ Paused."; MediaKey.NEXT -> "⏭ Next."; MediaKey.PREVIOUS -> "⏮ Previous." }
    }

    private fun brightness(c: QuickCommand.Brightness): String {
        val now = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255 }.getOrDefault(50)
        val pct = when (c.change) { Change.UP -> now + 25; Change.DOWN -> now - 25; else -> c.percent }.coerceIn(3, 100)
        return if (Switches.brightness(ctx, pct)) "Brightness: $pct%." else start(Intent(Settings.ACTION_DISPLAY_SETTINGS), "I opened Display settings; slide the brightness there.")
    }

    private fun global(a: GlobalAction): String {
        val (code, say) = when (a) {
            GlobalAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME to "Home."
            GlobalAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK to "Back."
            GlobalAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS to "Here are the open apps."
            GlobalAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to "Here are the notifications."
            GlobalAction.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS to "Here are the quick settings."
            GlobalAction.SCREENSHOT -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT to "Screenshot taken."
            GlobalAction.LOCK -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN to "Locked."
        }
        service()?.let { return if (it.performGlobalAction(code)) say else "The phone did not allow it." }
        // No Accessibility: the same keys through the shell.
        val cmd = when (a) {
            GlobalAction.HOME -> ShellCommands.key(ShellCommands.KEY_HOME)
            GlobalAction.BACK -> ShellCommands.key(ShellCommands.KEY_BACK)
            GlobalAction.RECENTS -> ShellCommands.key(ShellCommands.KEY_RECENTS)
            GlobalAction.NOTIFICATIONS -> ShellCommands.NOTIFICATIONS
            GlobalAction.QUICK_SETTINGS -> ShellCommands.QUICK_SETTINGS
            GlobalAction.SCREENSHOT -> ShellCommands.key(120)
            GlobalAction.LOCK -> ShellCommands.key(ShellCommands.KEY_SLEEP)
        }
        return if (Privileged.tryRun(cmd)) say else "This needs TUC on in Accessibility, or Shizuku."
    }

    private fun battery(): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Battery at $pct%" + if (bm.isCharging) ", charging." else "."
    }

    private fun time(): String {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "It is %d:%02d %s.".format(h12, c.get(Calendar.MINUTE), if (h < 12) "AM" else "PM")
    }

    private fun alarm(a: QuickCommand.Alarm): String {
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.hour).putExtra(AlarmClock.EXTRA_MINUTES, a.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, "TUC")
        val h12 = if (a.hour % 12 == 0) 12 else a.hour % 12
        return start(i, "Alarm set for %d:%02d %s.".format(h12, a.minute, if (a.hour < 12) "AM" else "PM"))
    }

    private fun timer(seconds: Int): String {
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val say = if (seconds % 60 == 0) "${seconds / 60} minute${if (seconds == 60) "" else "s"}" else "$seconds second${if (seconds == 1) "" else "s"}"
        return start(i, "Timer started: $say.")
    }

    // ---- people ---------------------------------------------------------------------------------

    private fun contact(who: String): ContactMatch.Entry? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) throw NeedContacts()
        val entries = mutableListOf<ContactMatch.Entry>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null,
        )?.use { cur -> while (cur.moveToNext()) entries += ContactMatch.Entry(cur.getString(0).orEmpty(), cur.getString(1).orEmpty()) }
        // "Tawagan ang kapatid ko": you told Jarvis who that is. Otherwise as the contacts have it.
        return ctx.tuc.memories.who(who)?.let { ContactMatch.best(it, entries) } ?: ContactMatch.best(who, entries)
    }

    private class NeedContacts : RuntimeException("First allow TUC to use contacts: ⚙ Settings ▸ \"Allow contacts and calls\" (or \"Give TUC full control\" with Shizuku).")

    private fun call(who: String): Outcome {
        val c = runCatching { contact(who) }.getOrElse { return Outcome.Done(it.message.orEmpty()) }
            ?: return Outcome.Done("I found no \"$who\" in your contacts.")
        return Outcome.Confirm("Call ${c.name} (${c.number})?") {
            val canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val i = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(c.number)))
            start(i, if (canCall) "Calling ${c.name}…" else "Tap the call button to call ${c.name}.")
        }
    }

    private fun text(who: String, body: String): String {
        val c = runCatching { contact(who) }.getOrElse { return it.message.orEmpty() } ?: return "I found no \"$who\" in your contacts."
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(c.number))).putExtra("sms_body", body)
        return start(i, "The text to ${c.name} is written. Tap send if it is right.")
    }

    private fun whatsapp(who: String, body: String): String {
        val c = runCatching { contact(who) }.getOrElse { return it.message.orEmpty() } ?: return "I found no \"$who\" in your contacts."
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${ContactMatch.international(c.number)}?text=" + Uri.encode(body)))
        return start(i, "The WhatsApp message to ${c.name} is written. Tap send if it is right.")
    }

    // ---- the internet ---------------------------------------------------------------------------

    private fun youtube(q: String): String {
        val app = Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(SearchManager.QUERY, q)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
        return start(app, "Searching YouTube: $q.", fallback = web)
    }

    private fun webSearch(q: String): String {
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))
        return start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q), "Searching: $q.", fallback = web)
    }

    private fun navigate(place: String): String {
        val maps = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place))).setPackage("com.google.android.apps.maps")
        val any = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
        return start(maps, "Here are directions to $place.", fallback = any)
    }

    private fun start(i: Intent, say: String, fallback: Intent? = null): String = try {
        (service() ?: ctx).startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); say
    } catch (e: ActivityNotFoundException) {
        if (fallback != null) start(fallback, say) else "No app on this phone can do that."
    } catch (e: SecurityException) {
        if (fallback != null) start(fallback, say) else "The phone did not allow it: ${e.message}"
    }
}

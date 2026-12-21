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
import com.tuc6.core.agent.AgentAction
import com.tuc6.core.agent.ContactMatch
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.QuickCommand.Change
import com.tuc6.core.agent.QuickCommand.GlobalAction
import com.tuc6.core.agent.QuickCommand.MediaKey
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Does a [QuickCommand] straight away with Android's own APIs: no screenshot and no AI. This is
 * AndroMate's action runner (termux-torch, termux-volume, termux-media-player, termux-battery-status,
 * termux-telephony-call, termux-sms-send...) as plain Android calls. Call off the main thread.
 */
class QuickHands(private val service: AccessibilityService, private val hands: PhoneHands) {
    sealed class Outcome {
        /** Done; [say] tells the user what happened. */
        data class Done(val say: String) : Outcome()
        /** Needs a yes first (a call); [go] does it and returns what to say. */
        data class Confirm(val question: String, val go: () -> String) : Outcome()
        /** Not something to do directly here: let the agent do it. */
        data object Agent : Outcome()
    }

    private val ctx: Context get() = service
    private val none = Frame(FrameSource.SCREEN, 1, 1, null)

    fun run(c: QuickCommand): Outcome = when (c) {
        is QuickCommand.Torch -> Outcome.Done(torch(c.on))
        is QuickCommand.Volume -> Outcome.Done(volume(c))
        is QuickCommand.Media -> Outcome.Done(media(c.key))
        is QuickCommand.Brightness -> Outcome.Done(brightness(c))
        // Without Shizuku a switch needs its settings screen and a tap: that is the agent's work.
        is QuickCommand.Switch -> if (!ShizukuShell.ready()) Outcome.Agent else hands.perform(AgentAction.Setting(c.toggle, c.on), none, 1f).let { r ->
            if (r.contains(" is now ")) Outcome.Done(said(c)) else Outcome.Done("Binuksan ko ang settings nito; pindutin ang switch.")
        }
        is QuickCommand.Global -> Outcome.Done(global(c.action))
        is QuickCommand.OpenApp -> hands.perform(AgentAction.OpenApp(c.name), none, 1f).let { r ->
            if (r.startsWith("opened ")) Outcome.Done("Binuksan ko ang ${r.removePrefix("opened ")}.") else Outcome.Agent
        }
        QuickCommand.Battery -> Outcome.Done(battery())
        QuickCommand.Time -> Outcome.Done(time())
        QuickCommand.Date -> Outcome.Done("Ngayon ay " + SimpleDateFormat("EEEE, MMMM d, yyyy", Locale("fil", "PH")).format(Calendar.getInstance().time) + ".")
        is QuickCommand.Alarm -> Outcome.Done(alarm(c))
        is QuickCommand.Timer -> Outcome.Done(timer(c.seconds))
        is QuickCommand.Call -> call(c.who)
        is QuickCommand.Text -> Outcome.Done(text(c.who, c.body))
        is QuickCommand.WhatsApp -> Outcome.Done(whatsapp(c.who, c.body))
        is QuickCommand.YouTube -> Outcome.Done(youtube(c.query))
        is QuickCommand.WebSearch -> Outcome.Done(webSearch(c.query))
        is QuickCommand.Navigate -> Outcome.Done(navigate(c.place))
        QuickCommand.Photo -> Outcome.Done(start(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Binuksan ko ang camera."))
    }

    private fun said(c: QuickCommand.Switch) = "${c.toggle.name.lowercase().replace('_', ' ')}: ${if (c.on) "naka-on na" else "naka-off na"}."

    // ---- the phone's own things ---------------------------------------------------------------

    private fun torch(on: Boolean): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { id ->
            val ch = cm.getCameraCharacteristics(id)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return "Walang flashlight ang phone na ito."
        return runCatching { cm.setTorchMode(id, on); if (on) "Naka-on na ang flashlight." else "Pinatay ko na ang flashlight." }
            .getOrElse { "Hindi ko ma-${if (on) "on" else "off"} ang flashlight (baka gamit ng camera)." }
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
        if (c.change == Change.MUTE) return "Naka-mute na."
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
        return when (key) { MediaKey.PLAY -> "▶ Itinuloy."; MediaKey.PAUSE -> "❚❚ Hininto."; MediaKey.NEXT -> "⏭ Susunod."; MediaKey.PREVIOUS -> "⏮ Nakaraan." }
    }

    private fun brightness(c: QuickCommand.Brightness): String {
        val now = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255 }.getOrDefault(50)
        val pct = when (c.change) { Change.UP -> now + 25; Change.DOWN -> now - 25; else -> c.percent }.coerceIn(3, 100)
        val r = hands.perform(AgentAction.Brightness(pct), none, 1f)
        return if (r.startsWith("brightness set")) "Liwanag: $pct%." else "Binuksan ko ang display settings; i-slide ang liwanag doon."
    }

    private fun global(a: GlobalAction): String {
        val (code, say) = when (a) {
            GlobalAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME to "Home."
            GlobalAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK to "Bumalik."
            GlobalAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS to "Ito ang mga bukas na app."
            GlobalAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to "Ito ang mga notification."
            GlobalAction.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS to "Ito ang quick settings."
            GlobalAction.SCREENSHOT -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT to "Na-screenshot na."
            GlobalAction.LOCK -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN to "Naka-lock na."
        }
        return if (service.performGlobalAction(code)) say else "Hindi pumayag ang phone."
    }

    private fun battery(): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "May $pct% na baterya" + if (bm.isCharging) ", at nagcha-charge." else "."
    }

    private fun time(): String {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val part = when (h) { in 0..4 -> "ng madaling araw"; in 5..11 -> "ng umaga"; 12 -> "ng tanghali"; in 13..17 -> "ng hapon"; else -> "ng gabi" }
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "Alas %d:%02d %s na.".format(h12, c.get(Calendar.MINUTE), part)
    }

    private fun alarm(a: QuickCommand.Alarm): String {
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.hour).putExtra(AlarmClock.EXTRA_MINUTES, a.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, "TUC")
        val h12 = if (a.hour % 12 == 0) 12 else a.hour % 12
        return start(i, "May alarm na sa %d:%02d %s.".format(h12, a.minute, if (a.hour < 12) "AM" else "PM"))
    }

    private fun timer(seconds: Int): String {
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val say = if (seconds % 60 == 0) "${seconds / 60} minuto" else "$seconds segundo"
        return start(i, "Nagsimula na ang timer: $say.")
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
        return ContactMatch.best(who, entries)
    }

    private class NeedContacts : RuntimeException("Payagan muna si TUC sa contacts: TUC6.0 app ▸ card 4 ▸ \"Payagan ang contacts at pagtawag\".")

    private fun call(who: String): Outcome {
        val c = runCatching { contact(who) }.getOrElse { return Outcome.Done(it.message.orEmpty()) }
            ?: return Outcome.Done("Wala akong nakitang \"$who\" sa contacts mo.")
        return Outcome.Confirm("Tatawagan ko si ${c.name} (${c.number})?") {
            val canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val i = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(c.number)))
            start(i, if (canCall) "Tinatawagan si ${c.name}…" else "Pindutin ang tawag para tawagan si ${c.name}.")
        }
    }

    private fun text(who: String, body: String): String {
        val c = runCatching { contact(who) }.getOrElse { return it.message.orEmpty() } ?: return "Wala akong nakitang \"$who\" sa contacts mo."
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(c.number))).putExtra("sms_body", body)
        return start(i, "Nakasulat na ang text para kay ${c.name}. Pindutin ang send kung tama.")
    }

    private fun whatsapp(who: String, body: String): String {
        val c = runCatching { contact(who) }.getOrElse { return it.message.orEmpty() } ?: return "Wala akong nakitang \"$who\" sa contacts mo."
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${ContactMatch.international(c.number)}?text=" + Uri.encode(body)))
        return start(i, "Nakasulat na ang WhatsApp para kay ${c.name}. Pindutin ang send kung tama.")
    }

    // ---- the internet ---------------------------------------------------------------------------

    private fun youtube(q: String): String {
        val app = Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(SearchManager.QUERY, q)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
        return start(app, "Hinahanap sa YouTube: $q.", fallback = web)
    }

    private fun webSearch(q: String): String {
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))
        return start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q), "Hinahanap: $q.", fallback = web)
    }

    private fun navigate(place: String): String {
        val maps = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place))).setPackage("com.google.android.apps.maps")
        val any = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
        return start(maps, "Ito ang daan papunta sa $place.", fallback = any)
    }

    private fun start(i: Intent, say: String, fallback: Intent? = null): String = try {
        service.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); say
    } catch (e: ActivityNotFoundException) {
        if (fallback != null) start(fallback, say) else "Walang app sa phone na kayang gawin ito."
    } catch (e: SecurityException) {
        if (fallback != null) start(fallback, say) else "Hindi pumayag ang phone: ${e.message}"
    }
}

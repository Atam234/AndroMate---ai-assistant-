package com.tuc6.core.agent

import com.tuc6.core.model.Pt

/**
 * The only shell TUC runs through Shizuku: fixed templates with numbers or fixed words filled
 * in. Nothing the model or the screen writes reaches the shell as text, so a web page that says
 * "run rm -rf" has nothing to run it with.
 */
object ShellCommands {
    fun setting(t: Toggle, on: Boolean): String {
        val en = if (on) "enable" else "disable"
        return when (t) {
            Toggle.WIFI -> "svc wifi $en"
            Toggle.BLUETOOTH -> "cmd bluetooth_manager $en || svc bluetooth $en"
            Toggle.MOBILE_DATA -> "svc data $en"
            Toggle.AIRPLANE -> "cmd connectivity airplane-mode $en"
            Toggle.DND -> "cmd notification set_dnd ${if (on) "on" else "off"}"
            Toggle.ROTATION -> "settings put system accelerometer_rotation ${if (on) 1 else 0}"
            Toggle.LOCATION -> "cmd location set-location-enabled $on || settings put secure location_mode ${if (on) 3 else 0}"
            Toggle.DARK_MODE -> "cmd uimode night ${if (on) "yes" else "no"}"
            Toggle.BATTERY_SAVER -> "cmd power set-mode ${if (on) 1 else 0} || settings put global low_power ${if (on) 1 else 0}"
            Toggle.NFC -> "svc nfc $en"
            Toggle.AUTO_BRIGHTNESS -> "settings put system screen_brightness_mode ${if (on) 1 else 0}"
        }
    }

    fun brightness(percent: Int): String {
        val v = (percent.coerceIn(0, 100) * 255 + 50) / 100
        return "settings put system screen_brightness_mode 0; settings put system screen_brightness $v"
    }

    fun tap(p: Pt) = "input tap ${p.x.toInt()} ${p.y.toInt()}"
    fun longPress(p: Pt) = "input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 700"
    fun swipe(from: Pt, to: Pt, ms: Int = 350) = "input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} $ms"
    fun key(code: Int) = "input keyevent $code"

    const val KEY_HOME = 3
    const val KEY_BACK = 4
    const val KEY_ENTER = 66
    const val KEY_RECENTS = 187
    const val NOTIFICATIONS = "cmd statusbar expand-notifications"

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val COMPONENT = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+$")
    private val PERMISSION = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private fun pkg(p: String) = p.also { require(PACKAGE.matches(it)) { "bad package name" } }

    /** A package name is letters, digits, dots and underscores; anything else never reaches the shell. */
    fun launch(packageName: String): String = "monkey -p ${pkg(packageName)} -c android.intent.category.LAUNCHER 1"

    /** Opens one screen of an app (TUC's own chat, when the agent needs to ask while working by shell). */
    fun start(component: String): String {
        require(COMPONENT.matches(component)) { "bad component" }
        return "am start -n $component --activity-single-top"
    }

    fun forceStop(packageName: String) = "am force-stop ${pkg(packageName)}"

    /** Ends the apps in the background (what "clear all" in recents does to memory). */
    const val CLOSE_ALL = "am kill-all"
    /** Frees app caches until the asked amount is free: asking for far more than the phone has clears them all. */
    const val CLEAR_CACHE = "pm trim-caches 4096G"
    const val REBOOT = "svc power reboot"
    const val SHUTDOWN = "svc power shutdown"
    const val QUICK_SETTINGS = "cmd statusbar expand-settings"
    const val SCREENSHOT_PNG = "screencap -p"
    /** The screen's controls as XML (when Accessibility is off): written where the shell user may, then printed. */
    const val UI_DUMP = "uiautomator dump /data/local/tmp/tuc-ui.xml >/dev/null 2>&1; cat /data/local/tmp/tuc-ui.xml"
    const val KEY_SLEEP = 223
    const val KEY_WAKE = 224
    const val KEY_PLAY_PAUSE = 85

    /**
     * Typing through the shell: printable ASCII only (input text cannot type other letters), quoted so
     * nothing in it is read by the shell. Spaces become %s, which is how input text writes a space.
     * Null when the text has anything else.
     */
    fun text(s: String): String? {
        if (s.isEmpty() || s.length > 500 || s.any { it.code !in 32..126 }) return null
        val words = s.replace(" ", "%s")
        return "input text '" + words.replace("'", "'\\''") + "'"
    }

    /** Opens a web link: http(s) only, no spaces or control characters, quoted for the shell. */
    fun view(url: String): String? {
        if (!Regex("^https?://[^\\s]+$").matches(url) || url.length > 2000 || url.any { it.code < 32 || it.code == 127 }) return null
        return "am start -a android.intent.action.VIEW -d '" + url.replace("'", "'\\''") + "'"
    }

    /** Opens a settings screen by its action name (android.settings.WIFI_SETTINGS...). */
    fun startAction(action: String): String {
        require(Regex("^[A-Za-z][A-Za-z0-9_.]+$").matches(action)) { "bad action" }
        return "am start -a $action"
    }

    // ---- setting TUC up with the shell's own rights (Shizuku or root) -----------------------------

    fun grant(packageName: String, permission: String): String {
        require(PERMISSION.matches(permission)) { "bad permission" }
        return "pm grant ${pkg(packageName)} $permission"
    }

    /** Lets an app change system settings (brightness, rotation) without the shell. */
    fun allowWriteSettings(packageName: String) = "appops set ${pkg(packageName)} WRITE_SETTINGS allow"

    /** Lets an app float over others (the chat head while TUC is off in Accessibility). */
    fun allowOverlay(packageName: String) = "appops set ${pkg(packageName)} SYSTEM_ALERT_WINDOW allow"

    /** Takes an app off battery optimisation, so the system does not stop it. */
    fun keepAwake(packageName: String) = "cmd deviceidle whitelist +${pkg(packageName)}"

    fun allowNotificationListener(component: String): String {
        require(COMPONENT.matches(component)) { "bad component" }
        return "cmd notification allow_listener $component"
    }
}

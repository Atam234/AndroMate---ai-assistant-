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

    /** A package name is letters, digits, dots and underscores; anything else never reaches the shell. */
    fun launch(packageName: String): String {
        require(Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$").matches(packageName)) { "bad package name" }
        return "monkey -p $packageName -c android.intent.category.LAUNCHER 1"
    }
}

package com.tuc6.app.agent

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Toggle

/**
 * System switches and brightness, the most direct way this phone allows: the shell (Shizuku or
 * root) first, then the app's own right to change system settings, and last the settings screen
 * where the user (or the agent) flips the switch.
 */
object Switches {
    sealed class Result {
        data class Done(val say: String) : Result()
        /** Could not do it directly: [screen] is where the switch is. */
        data class Screen(val screen: Intent) : Result()
    }

    fun set(ctx: Context, t: Toggle, on: Boolean): Result {
        if (Privileged.ready()) {
            val (code, out) = runCatching { Privileged.run(ShellCommands.setting(t, on)) }.getOrElse { -1 to (it.message ?: "") }
            if (code == 0) return Result.Done(said(t, on))
            if (out.isNotBlank()) android.util.Log.w("TUC", "shell ${t.name}: $out")
        }
        if (Settings.System.canWrite(ctx)) {
            when (t) {
                Toggle.ROTATION -> { Settings.System.putInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0); return Result.Done(said(t, on)) }
                Toggle.AUTO_BRIGHTNESS -> {
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, if (on) 1 else 0); return Result.Done(said(t, on))
                }
                else -> Unit
            }
        }
        return Result.Screen(Intent(screen(t)))
    }

    fun screen(t: Toggle): String = when (t) {
        Toggle.WIFI -> Settings.Panel.ACTION_WIFI
        Toggle.MOBILE_DATA -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
        Toggle.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
        Toggle.AIRPLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
        Toggle.DND -> "android.settings.ZEN_MODE_SETTINGS"
        Toggle.ROTATION, Toggle.DARK_MODE, Toggle.AUTO_BRIGHTNESS -> Settings.ACTION_DISPLAY_SETTINGS
        Toggle.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        Toggle.BATTERY_SAVER -> Settings.ACTION_BATTERY_SAVER_SETTINGS
        Toggle.NFC -> Settings.Panel.ACTION_NFC
    }

    fun name(t: Toggle) = when (t) {
        Toggle.WIFI -> "Wi-Fi"; Toggle.BLUETOOTH -> "Bluetooth"; Toggle.MOBILE_DATA -> "Mobile data"; Toggle.AIRPLANE -> "Airplane mode"
        Toggle.DND -> "Do not disturb"; Toggle.ROTATION -> "Auto-rotate"; Toggle.LOCATION -> "Location"; Toggle.DARK_MODE -> "Dark mode"
        Toggle.BATTERY_SAVER -> "Battery saver"; Toggle.NFC -> "NFC"; Toggle.AUTO_BRIGHTNESS -> "Auto-brightness"
    }

    fun said(t: Toggle, on: Boolean) = "${name(t)}: ${if (on) "naka-on na" else "naka-off na"}."

    /** Brightness 0..100: the shell, else the app's own settings right; false when neither is there. */
    fun brightness(ctx: Context, percent: Int): Boolean {
        if (Privileged.tryRun(ShellCommands.brightness(percent))) return true
        if (!Settings.System.canWrite(ctx)) return false
        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (percent * 255 + 50) / 100)
        return true
    }
}

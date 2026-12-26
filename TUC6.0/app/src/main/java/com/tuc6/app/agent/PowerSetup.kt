package com.tuc6.app.agent

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.notify.TucNotifications
import com.tuc6.app.tuc
import com.tuc6.core.agent.ShellCommands

/**
 * One tap, and Shizuku (or root) gives TUC everything it can use: the right to write secure
 * settings (so TUC turns itself back on in Accessibility whenever Android turns it off), the
 * microphone, camera, contacts and calls, reading notifications, changing system settings, and
 * a place on the battery whitelist. Each step is a fixed template with TUC's own names in it.
 */
object PowerSetup {
    data class Step(val name: String, val ok: Boolean)

    fun canWriteSecure(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun notificationsAllowed(ctx: Context): Boolean =
        Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty().contains(ctx.packageName)

    fun batteryFree(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    /** Everything at once. Call off the main thread; needs Shizuku or root. */
    fun giveAll(ctx: Context): List<Step> {
        check(Privileged.ready()) { "Shizuku or root is needed" }
        val pkg = ctx.packageName
        val steps = mutableListOf<Step>()
        fun step(name: String, cmd: String) { steps += Step(name, runCatching { Privileged.run(cmd).first == 0 }.getOrDefault(false)) }
        step("Write secure settings (so TUC turns itself back on)", ShellCommands.grant(pkg, Manifest.permission.WRITE_SECURE_SETTINGS))
        // Android 13+ hides Accessibility from apps installed outside a store until this is allowed.
        if (Build.VERSION.SDK_INT >= 33) runCatching { Privileged.run("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow") }
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        steps += Step("Microphone, camera, contacts, calls", perms.all { p -> runCatching { Privileged.run(ShellCommands.grant(pkg, p)).first == 0 }.getOrDefault(false) })
        step("Change system settings (brightness, rotation)", ShellCommands.allowWriteSettings(pkg))
        step("Float over other apps (the chat bubble, when you turn it on)", ShellCommands.allowOverlay(pkg))
        step("Battery saver will not stop TUC", ShellCommands.keepAwake(pkg))
        step("Read notifications", ShellCommands.allowNotificationListener(ComponentName(ctx, TucNotifications::class.java).flattenToString()))
        steps += Step("Turn on TUC in Accessibility", AccessGuard.ensureOn(ctx))
        return steps
    }
}

/**
 * Keeps TUC on in Accessibility. Android turns an accessibility service off after crashes, battery
 * saving or an update; with the right to write secure settings (granted once through Shizuku or
 * root), TUC writes itself back into the list, which also makes Android bind it again.
 */
object AccessGuard {
    private fun me(ctx: Context) = ComponentName(ctx, TucAccessibilityService::class.java).flattenToString()

    fun enabledInSettings(ctx: Context): Boolean =
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { it.startsWith("${ctx.packageName}/") }

    /** Puts TUC on (again). [rebind]: take it out first, so a service that is listed but not running starts. */
    fun ensureOn(ctx: Context, rebind: Boolean = false): Boolean {
        if (!PowerSetup.canWriteSecure(ctx)) return false
        return runCatching {
            val cr = ctx.contentResolver
            val others = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').filter { it.isNotBlank() && !it.startsWith("${ctx.packageName}/") }
            if (rebind || !enabledInSettings(ctx)) {
                if (rebind) { Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":")); Thread.sleep(300) }
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me(ctx)).joinToString(":"))
            }
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        }.getOrDefault(false)
    }

    /**
     * When the app opens or a request needs the screen: TUC is not running, so put it back on.
     * Returns true when it is running (or came up within [waitMs]). Call off the main thread.
     */
    fun heal(ctx: Context, waitMs: Long = 2500): Boolean {
        if (TucAccessibilityService.instance != null) return true
        if (!ctx.tuc.settings.keepOn || !PowerSetup.canWriteSecure(ctx)) return false
        ensureOn(ctx, rebind = enabledInSettings(ctx))
        val until = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < until) { if (TucAccessibilityService.instance != null) return true; Thread.sleep(100) }
        return TucAccessibilityService.instance != null
    }
}

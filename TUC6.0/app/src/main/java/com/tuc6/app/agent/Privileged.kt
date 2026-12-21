package com.tuc6.app.agent

import android.content.Context
import com.tuc6.app.tuc

/**
 * The phone's shell rights, from whichever is there: Shizuku (ADB rights, no root needed) or root.
 * With either, TUC flips system switches, closes apps, types and taps without Accessibility,
 * reads the screen with screencap and uiautomator, and sets itself up (permissions, staying on).
 */
object Privileged {
    enum class Via(val label: String) { SHIZUKU("Shizuku"), ROOT("Root"), NONE("") }

    private lateinit var app: com.tuc6.app.TucApp
    fun init(ctx: Context) { app = ctx.tuc }

    fun via(): Via = when {
        ShizukuShell.ready() -> Via.SHIZUKU
        ::app.isInitialized && RootShell.ready(app) -> Via.ROOT
        else -> Via.NONE
    }

    fun ready(): Boolean = via() != Via.NONE

    /** Runs one fixed template; returns the exit code and output. Call off the main thread. */
    fun run(command: String, timeoutMs: Long = 8000): Pair<Int, String> = when (via()) {
        Via.SHIZUKU -> ShizukuShell.run(command, timeoutMs)
        Via.ROOT -> RootShell.run(command, timeoutMs)
        Via.NONE -> throw IllegalStateException("Shizuku or root is needed")
    }

    fun bytes(command: String, timeoutMs: Long = 8000): ByteArray = when (via()) {
        Via.SHIZUKU -> ShizukuShell.bytes(command, timeoutMs)
        Via.ROOT -> RootShell.bytes(command, timeoutMs)
        Via.NONE -> throw IllegalStateException("Shizuku or root is needed")
    }

    /** Runs it when the rights are there; true when it worked. */
    fun tryRun(command: String): Boolean = ready() && runCatching { run(command).first == 0 }.getOrDefault(false)
}

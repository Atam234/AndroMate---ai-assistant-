package com.tuc6.app.agent

import com.tuc6.app.TucApp
import java.util.concurrent.TimeUnit

/**
 * The other way to the phone's own rights: root (Magisk, KernelSU...), for phones that have it.
 * Used only after the user turns it on and `su` answers as root once. The same fixed templates as
 * Shizuku ([com.tuc6.core.agent.ShellCommands]) are the only thing it runs.
 */
object RootShell {
    @Volatile private var verified = false

    /** On in the settings, and `su` was seen to work. */
    fun ready(app: TucApp): Boolean = app.settings.useRoot && verified

    /** Asks `su` once (the root manager shows its prompt); true when it runs as root. */
    fun check(): Boolean {
        verified = runCatching { run("id", 15_000).second.contains("uid=0") }.getOrDefault(false)
        return verified
    }

    fun run(command: String, timeoutMs: Long = 8000): Pair<Int, String> {
        val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = Thread { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }.apply { start() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { p.destroy(); throw IllegalStateException("timed out: $command") }
        reader.join(500)
        return p.exitValue() to out.toString().trim()
    }

    fun bytes(command: String, timeoutMs: Long = 8000): ByteArray {
        val p = ProcessBuilder("su", "-c", command).start()
        var data = ByteArray(0)
        val reader = Thread { runCatching { data = p.inputStream.readBytes() } }.apply { start() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { p.destroy(); throw IllegalStateException("timed out: $command") }
        reader.join(2000)
        return data
    }
}

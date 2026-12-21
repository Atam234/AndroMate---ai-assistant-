package com.tuc6.app.agent

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

/**
 * Shizuku gives TUC the phone's ADB shell without root: flip Wi-Fi, Bluetooth, data and other
 * switches directly, set brightness, press keys. Only [com.tuc6.core.agent.ShellCommands]
 * templates are run; the model never writes shell text.
 *
 * Shizuku itself is a separate app (start it once with Wireless debugging); TUC then asks it for
 * permission the way an app asks for the camera.
 */
object ShizukuShell {
    const val REQUEST_CODE = 6006

    /** The Shizuku app is installed and running. */
    fun running(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /** Running, and TUC may use it. */
    fun ready(): Boolean = running() && !Shizuku.isPreV11() &&
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    fun requestPermission() { if (running() && !ready()) Shizuku.requestPermission(REQUEST_CODE) }

    fun status(): String = when {
        ready() -> "Shizuku: ON"
        running() -> "Shizuku: tumatakbo pero hindi pa pinapayagan si TUC"
        else -> "Shizuku: OFF"
    }

    /** Runs one shell line as the shell user; returns the exit code and output. */
    fun run(command: String, timeoutMs: Long = 8000): Pair<Int, String> {
        val p = process(command)
        val out = StringBuilder()
        val reader = Thread { runCatching { out.append(p.inputStream.bufferedReader().readText()); out.append(p.errorStream.bufferedReader().readText()) } }.apply { start() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { p.destroy(); throw IllegalStateException("timed out: $command") }
        reader.join(500)
        return p.exitValue() to out.toString().trim()
    }

    /** The raw output of one command (a PNG from screencap). */
    fun bytes(command: String, timeoutMs: Long = 8000): ByteArray {
        val p = process(command)
        var data = ByteArray(0)
        val reader = Thread { runCatching { data = p.inputStream.readBytes() } }.apply { start() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { p.destroy(); throw IllegalStateException("timed out: $command") }
        reader.join(2000)
        return data
    }

    private fun process(command: String): Process {
        check(ready()) { "Shizuku is not ready" }
        // newProcess is private in API 13 but still the simplest way to run one command; the
        // alternative (a bound UserService) is much more code for the same result.
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
    }
}

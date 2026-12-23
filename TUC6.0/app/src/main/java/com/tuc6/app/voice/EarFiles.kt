package com.tuc6.app.voice

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * The files of the phone's own ear ([PhoneEar]): Omnilingual ASR by Meta (Apache 2.0), as packed by
 * sherpa-onnx on GitHub. Too big for the APK, so it is fetched once, when the user asks for it. A
 * download that breaks off goes on where it stopped; what arrives is used only when it is exactly
 * the file TUC was tested with.
 */
object EarFiles {
    /** What to fetch; a test puts a small one here. */
    class Pack(val url: String, val bytes: Long, val sha256: String, val unpacked: Long)

    var pack = Pack(
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12.tar.bz2",
        292_571_207L, "cdcd0559c7c73efed54209a926e321afc914d046c5fdbf3665f00dc78180e5ed", 365_500_000L,
    )

    sealed class State {
        data object None : State()
        /** [done]: 0..1. */
        data class Coming(val what: String, val done: Float) : State()
        data class Failed(val why: String) : State()
        data object Ready : State()
    }

    @Volatile private var now: State? = null
    @Volatile private var stop = false
    private var worker: Thread? = null

    private fun dir(ctx: Context) = File(ctx.noBackupFilesDir, "ear")
    fun model(ctx: Context) = File(dir(ctx), MODEL)
    fun tokens(ctx: Context) = File(dir(ctx), TOKENS)
    /** Written last, so files that were cut off half way never count. */
    private fun mark(ctx: Context) = File(dir(ctx), "complete")

    fun ready(ctx: Context) = mark(ctx).exists()
    fun state(ctx: Context): State = now?.takeIf { it !is State.Ready } ?: if (ready(ctx)) State.Ready else State.None
    /** Part of it is here already. */
    fun begun(ctx: Context) = part(ctx).length() > 0
    private fun part(ctx: Context) = File(dir(ctx), "pack.part")

    /** Why this phone cannot have it, or "". */
    fun hinders(ctx: Context): String {
        val memory = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        if (memory in 1 until LEAST_MEMORY) return "This phone has too little memory for it (it needs 6 GB)."
        val free = runCatching { StatFs(ctx.noBackupFilesDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        val need = pack.bytes - part(ctx).length() + pack.unpacked + SPARE
        return if (free < need) "It needs ${need / 1_000_000} MB of free space, and there is only ${free / 1_000_000} MB." else ""
    }

    /** Fetches and unpacks it on a thread of its own; [state] tells how far it is. */
    @Synchronized fun fetch(ctx: Context) {
        val app = ctx.applicationContext
        if (worker?.isAlive == true || ready(app)) return
        hinders(app).takeIf { it.isNotEmpty() }?.let { now = State.Failed(it); return }
        stop = false
        now = State.Coming(DOWNLOADING, 0f)
        worker = Thread({
            now = try {
                dir(app).mkdirs()
                download(part(app))
                if (stop) null else { check(part(app)); unpack(app); if (stop) null else State.Ready }
            } catch (e: Exception) {
                State.Failed(if (e is Wrong) e.message!! else "It broke off (${e.message ?: e.javaClass.simpleName}). Tap to go on from there.")
            }
        }, "tuc-ear-files").apply { isDaemon = true; start() }
    }

    /** Stops the download; what is here already stays for the next time. */
    fun pause() { stop = true }

    /** Frees the space. */
    @Synchronized fun remove(ctx: Context) {
        stop = true
        PhoneEar.release()
        mark(ctx).delete(); dir(ctx).deleteRecursively(); now = null
    }

    private class Wrong(why: String) : IOException(why)

    private fun download(to: File) {
        var tries = 0
        while (to.length() < pack.bytes && !stop) {
            val had = to.length()
            try { piece(to, had) } catch (e: IOException) {
                if (e is Wrong || stop) throw e
                // Going on after a break costs nothing; only one that gets nowhere is given up.
                if (to.length() > had) tries = 0
                if (++tries >= TRIES) throw e
                Thread.sleep(PAUSE_MS * tries)
            }
        }
    }

    private fun piece(to: File, from: Long) {
        val c = URI.create(pack.url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        try {
            val code = c.responseCode
            if (code != 200 && code != 206) throw IOException("GitHub answered $code")
            // Without a range the whole file comes again: start over.
            val goesOn = code == 206
            java.io.FileOutputStream(to, goesOn).use { out ->
                c.inputStream.use { copy(it, if (goesOn) from else 0L, out) }
            }
        } finally { c.disconnect() }
    }

    private fun copy(from: InputStream, had: Long, to: java.io.OutputStream) {
        val b = ByteArray(1 shl 16)
        var all = had
        while (!stop) {
            val n = from.read(b)
            if (n < 0) return
            to.write(b, 0, n); all += n
            if (all > pack.bytes) throw Wrong("The file on GitHub is not the one TUC knows.")
            now = State.Coming(DOWNLOADING, all.toFloat() / pack.bytes)
        }
    }

    private fun check(f: File) {
        now = State.Coming(CHECKING, 1f)
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        if (d.digest().joinToString("") { "%02x".format(it) } != pack.sha256) { f.delete(); throw Wrong("What arrived was damaged. Tap to fetch it again.") }
    }

    private fun unpack(ctx: Context) {
        var out = 0L
        TarArchiveInputStream(BZip2CompressorInputStream(part(ctx).inputStream().buffered(1 shl 16), true)).use { tar ->
            while (!stop) {
                val e = tar.nextEntry ?: break
                // Only the two files TUC needs, under TUC's own names: a path in the archive counts for nothing.
                val name = e.name.substringAfterLast('/')
                if (!e.isFile || name != MODEL && name != TOKENS) continue
                File(dir(ctx), name).outputStream().use { o ->
                    val b = ByteArray(1 shl 16)
                    while (!stop) { val n = tar.read(b); if (n < 0) break; o.write(b, 0, n); out += n; now = State.Coming(UNPACKING, (out.toFloat() / pack.unpacked).coerceAtMost(1f)) }
                }
            }
        }
        if (stop) return
        if (!model(ctx).exists() || !tokens(ctx).exists()) throw Wrong("The file on GitHub is not the one TUC knows.")
        part(ctx).delete()
        mark(ctx).writeText(pack.sha256)
    }

    private const val MODEL = "model.int8.onnx"
    private const val TOKENS = "tokens.txt"
    const val DOWNLOADING = "Downloading"
    const val CHECKING = "Checking"
    const val UNPACKING = "Unpacking"
    /** A phone sold with 6 GB reports a little over 5. */
    private const val LEAST_MEMORY = 5_000_000_000L
    private const val SPARE = 200_000_000L
    private const val TRIES = 6
    private const val PAUSE_MS = 1500L
}

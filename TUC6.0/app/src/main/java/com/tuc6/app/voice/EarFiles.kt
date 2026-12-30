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
 * The files of one of the phone's own ears, from GitHub. Too big for the APK, so they are fetched
 * once, when the user asks for it. A download that breaks off goes on where it stopped; what arrives
 * is used only when it is exactly the file TUC was tested with. [files]: what is kept of the archive.
 * [least]: how much memory the phone must have, said as [needs]. [free]: lets go of the files.
 */
open class EarPack(
    private val folder: String, private val files: List<String>, var pack: Pack,
    private val least: Long, private val needs: String, private val free: () -> Unit,
) {
    /** What to fetch; a test puts a small one here. */
    class Pack(val url: String, val bytes: Long, val sha256: String, val unpacked: Long)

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

    private fun dir(ctx: Context) = File(ctx.noBackupFilesDir, folder)
    protected fun file(ctx: Context, name: String) = File(dir(ctx), name)
    /** Written last, so files that were cut off half way never count. */
    private fun mark(ctx: Context) = File(dir(ctx), "complete")

    fun ready(ctx: Context) = mark(ctx).exists()
    fun state(ctx: Context): State = now?.takeIf { it !is State.Ready } ?: if (ready(ctx)) State.Ready else State.None
    /** Part of it is here already. */
    fun begun(ctx: Context) = part(ctx).length() > 0
    private fun part(ctx: Context) = File(dir(ctx), "pack.part")

    /** This phone has the memory for it. */
    fun fits(ctx: Context): Boolean = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem.let { it <= 0 || it >= least }

    /** Why this phone cannot have it, or "". */
    fun hinders(ctx: Context): String {
        if (!fits(ctx)) return "This phone has too little memory for it (it needs $needs)."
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
        }, "tuc-$folder").apply { isDaemon = true; start() }
    }

    /** Stops the download; what is here already stays for the next time. */
    fun pause() { stop = true }

    /** Frees the space. */
    @Synchronized fun remove(ctx: Context) {
        stop = true
        free()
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
                // Only the files TUC needs, under TUC's own names: a path in the archive counts for nothing.
                val name = e.name.substringAfterLast('/')
                if (!e.isFile || name !in files) continue
                File(dir(ctx), name).outputStream().use { o ->
                    val b = ByteArray(1 shl 16)
                    while (!stop) { val n = tar.read(b); if (n < 0) break; o.write(b, 0, n); out += n; now = State.Coming(UNPACKING, (out.toFloat() / pack.unpacked).coerceAtMost(1f)) }
                }
            }
        }
        if (stop) return
        if (files.any { !file(ctx, it).exists() }) throw Wrong("The file on GitHub is not the one TUC knows.")
        part(ctx).delete()
        mark(ctx).writeText(pack.sha256)
    }

    companion object {
        const val DOWNLOADING = "Downloading"
        const val CHECKING = "Checking"
        const val UNPACKING = "Unpacking"
        private const val SPARE = 200_000_000L
        private const val TRIES = 6
        private const val PAUSE_MS = 1500L
        private const val FROM = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
        internal fun at(name: String) = "$FROM$name.tar.bz2"

        /** Both ears, the small one first. */
        val all: List<EarPack> get() = listOf(QuickEarFiles, EarFiles)
        /** What is not here yet and would work on this phone. */
        fun missing(ctx: Context) = all.filter { !it.ready(ctx) && it.fits(ctx) }
        fun coming(ctx: Context) = all.any { it.state(ctx) is State.Coming }
        /** Fetches all that is missing, or stops doing so. */
        fun toggle(ctx: Context) {
            if (coming(ctx)) { all.forEach { it.pause() }; return }
            PhoneEar.forgive(); QuickEar.forgive()
            missing(ctx).forEach { it.fetch(ctx) }
        }
        /** How far all that is being fetched is, 0..1. */
        fun progress(ctx: Context): Float {
            val on = all.mapNotNull { p -> (p.state(ctx) as? State.Coming)?.let { p.pack.bytes to it.done } }
            return if (on.isEmpty()) 0f else (on.sumOf { it.first * it.second.toDouble() } / on.sumOf { it.first }).toFloat()
        }
        /** The size of all that is missing, as people read it. */
        fun size(ctx: Context) = "${missing(ctx).sumOf { it.pack.bytes } / 1_000_000} MB"
    }
}

/** [PhoneEar]: Omnilingual ASR by Meta (Apache 2.0), as packed by sherpa-onnx. */
object EarFiles : EarPack(
    "ear", listOf("model.int8.onnx", "tokens.txt"),
    Pack(at("sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12"), 292_571_207L, "cdcd0559c7c73efed54209a926e321afc914d046c5fdbf3665f00dc78180e5ed", 365_500_000L),
    least = 5_000_000_000L, needs = "6 GB", free = { PhoneEar.release() }, // a phone sold with 6 GB reports a little over 5
) {
    fun model(ctx: Context) = file(ctx, "model.int8.onnx")
    fun tokens(ctx: Context) = file(ctx, "tokens.txt")
}

/** [QuickEar]: a streaming FastConformer transducer by NVIDIA (CC BY 4.0), as packed by sherpa-onnx. */
object QuickEarFiles : EarPack(
    "ear-quick", listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
    Pack(at("sherpa-onnx-nemo-streaming-fast-conformer-transducer-en-480ms-int8"), 105_913_204L, "da93061cbf7b708b6b65976f70b29f519be29df750d8cdcabf98c65645930f13", 137_000_000L),
    least = 2_500_000_000L, needs = "3 GB", free = { QuickEar.release() },
) {
    fun encoder(ctx: Context) = file(ctx, "encoder.int8.onnx")
    fun decoder(ctx: Context) = file(ctx, "decoder.int8.onnx")
    fun joiner(ctx: Context) = file(ctx, "joiner.int8.onnx")
    fun tokens(ctx: Context) = file(ctx, "tokens.txt")
}

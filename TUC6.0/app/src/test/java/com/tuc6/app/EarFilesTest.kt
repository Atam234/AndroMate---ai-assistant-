package com.tuc6.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.voice.EarFiles
import com.tuc6.app.voice.EarPack
import com.tuc6.app.voice.EarPack.State
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/** Fetching the phone's own ear: over a line that breaks, and never anything but the file TUC knows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EarFilesTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val usual = EarFiles.pack
    private val server = MockWebServer()
    private val model = Random(1).nextBytes(300_000)
    private val archive = ByteArrayOutputStream().also { out ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(out)).use { t ->
            fun put(name: String, b: ByteArray) { t.putArchiveEntry(TarArchiveEntry(name).apply { size = b.size.toLong() }); t.write(b); t.closeArchiveEntry() }
            put("ear/README.md", "hello".toByteArray()); put("ear/../../model.int8.onnx", model); put("ear/tokens.txt", "a 0".toByteArray())
        }
    }.toByteArray()
    private val ranges = CopyOnWriteArrayList<String>()

    private fun serve(breaksOnce: Boolean) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val range = r.getHeader("Range").orEmpty().also { ranges += it }
                val from = range.substringAfter("=", "0").trimEnd('-').toInt()
                val body = MockResponse().setResponseCode(if (range.isEmpty()) 200 else 206).setBody(Buffer().write(archive, from, archive.size - from))
                return if (breaksOnce && ranges.size == 1) body.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) else body
            }
        }
        server.start()
    }
    private fun pack(sha: String = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }) { EarFiles.pack = EarPack.Pack(server.url("/ear.tar.bz2").toString(), archive.size.toLong(), sha, model.size + 3L) }
    private fun fetched(): State { val end = System.currentTimeMillis() + 20_000; while (EarFiles.state(ctx) is State.Coming && System.currentTimeMillis() < end) Thread.sleep(20); return EarFiles.state(ctx) }

    @Before fun space() = ShadowStatFs.registerStats(ctx.noBackupFilesDir, 1_000_000, 900_000, 900_000)
    @After fun back() { EarFiles.remove(ctx); EarFiles.pack = usual; server.shutdown() }

    @Test fun aBrokenDownloadGoesOnWhereItStopped() {
        serve(breaksOnce = true); pack()
        assertEquals(State.None, EarFiles.state(ctx))
        EarFiles.fetch(ctx)
        assertEquals(State.Ready, fetched())
        assertTrue(EarFiles.ready(ctx) && !EarFiles.begun(ctx))
        assertArrayEquals(model, EarFiles.model(ctx).readBytes())
        assertEquals("a 0", EarFiles.tokens(ctx).readText())
        // A path in the archive does not lead out of the folder.
        assertEquals(setOf("complete", "model.int8.onnx", "tokens.txt"), EarFiles.model(ctx).parentFile!!.list()!!.toSet())
        assertEquals("", ranges[0]); assertTrue("$ranges", ranges.size == 2 && ranges[1].startsWith("bytes="))
        EarFiles.remove(ctx)
        assertFalse(EarFiles.ready(ctx) || EarFiles.model(ctx).exists())
        assertEquals(State.None, EarFiles.state(ctx))
    }

    /** One button for both ears; a phone with little memory gets the small one. */
    @Test fun oneTapFetchesWhatIsMissingAndFits() {
        val memory = org.robolectric.Shadows.shadowOf(ctx.getSystemService(android.app.ActivityManager::class.java))
        fun phone(gb: Long) = memory.setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = gb * 940_000_000; availMem = totalMem / 2 })
        phone(8); assertEquals("398 MB", EarPack.size(ctx))
        phone(4); assertEquals("105 MB", EarPack.size(ctx)); assertEquals(listOf(com.tuc6.app.voice.QuickEarFiles), EarPack.missing(ctx))
        phone(2); assertTrue(EarPack.missing(ctx).isEmpty())
        phone(8); serve(breaksOnce = false); pack()
        val small = com.tuc6.app.voice.QuickEarFiles.pack
        try {
            com.tuc6.app.voice.QuickEarFiles.pack = EarPack.Pack(server.url("/none").toString(), 10, "00", 10)
            EarPack.toggle(ctx)
            assertEquals(State.Ready, fetched())
            assertEquals(listOf(com.tuc6.app.voice.QuickEarFiles), EarPack.missing(ctx))
        } finally { com.tuc6.app.voice.QuickEarFiles.pack = small; com.tuc6.app.voice.QuickEarFiles.remove(ctx) }
    }

    /** The real thing, from GitHub (292 MB, some minutes): only with EAR_REAL=1. */
    @Test fun theRealFileArrivesAndIsTheOneExpected() {
        org.junit.Assume.assumeTrue(System.getenv("EAR_REAL") == "1")
        ShadowStatFs.registerStats(ctx.noBackupFilesDir, 10_000_000, 9_000_000, 9_000_000)
        val began = System.currentTimeMillis()
        EarFiles.fetch(ctx)
        while (EarFiles.state(ctx) is State.Coming && System.currentTimeMillis() - began < 900_000) Thread.sleep(500)
        assertEquals(State.Ready, EarFiles.state(ctx))
        println("real ear: ${EarFiles.model(ctx).length()} + ${EarFiles.tokens(ctx).length()} bytes in ${(System.currentTimeMillis() - began) / 1000} s")
        assertEquals(365_352_120L, EarFiles.model(ctx).length())
    }

    /** The quick ear, for real (105 MB): only with EAR_REAL=1 or QUICK_REAL=1. */
    @Test fun theRealQuickEarArrivesToo() {
        org.junit.Assume.assumeTrue(System.getenv("EAR_REAL") == "1" || System.getenv("QUICK_REAL") == "1")
        ShadowStatFs.registerStats(ctx.noBackupFilesDir, 10_000_000, 9_000_000, 9_000_000)
        val began = System.currentTimeMillis(); val quick = com.tuc6.app.voice.QuickEarFiles
        try {
            quick.fetch(ctx)
            while (quick.state(ctx) is State.Coming && System.currentTimeMillis() - began < 600_000) Thread.sleep(500)
            assertEquals(State.Ready, quick.state(ctx))
            val files = listOf(quick.encoder(ctx), quick.decoder(ctx), quick.joiner(ctx), quick.tokens(ctx))
            println("real quick ear: ${files.map { it.length() }} bytes in ${(System.currentTimeMillis() - began) / 1000} s")
            assertTrue(files.all { it.length() > 5_000 } && files.sumOf { it.length() } <= quick.pack.unpacked)
        } finally { quick.remove(ctx) }
    }

    @Test fun aFullPhoneIsToldSo() {
        ShadowStatFs.registerStats(ctx.noBackupFilesDir, 1_000_000, 100, 100)
        EarFiles.fetch(ctx)
        assertTrue("${EarFiles.state(ctx)}", "free space" in (EarFiles.state(ctx) as State.Failed).why)
    }

    @Test fun anotherFileIsNeverUsed() {
        serve(breaksOnce = false); pack(sha = "00")
        EarFiles.fetch(ctx)
        assertTrue("${fetched()}", (EarFiles.state(ctx) as State.Failed).why.startsWith("What arrived was damaged"))
        assertFalse(EarFiles.ready(ctx) || EarFiles.begun(ctx) || EarFiles.model(ctx).exists())
    }
}

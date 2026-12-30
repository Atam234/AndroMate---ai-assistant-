package com.tuc6.app.voice

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * A speech model on the phone: loaded when someone starts to speak, let go a few minutes after the
 * last order, used on one thread of its own. [needs]: the memory that must be free for it.
 */
internal class Kept<E : Any>(name: String, private val files: () -> EarPack, private val needs: Long, private val make: (Context) -> E, private val free: (E) -> Unit) {
    private val thread = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, name).apply { isDaemon = true } }
    private var model: E? = null
    private var leaving: ScheduledFuture<*>? = null
    /** Why it does not work on this phone. */
    @Volatile var trouble = ""; private set
    /** Too little memory was free just now: until then others hear. */
    @Volatile private var shortUntil = 0L

    fun usable(ctx: Context) = trouble.isEmpty() && SystemClock.elapsedRealtime() >= shortUntil && files().ready(ctx)

    /** Someone is about to speak. */
    fun warm(ctx: Context) { if (usable(ctx)) run(ctx) { } }

    /** Does [work] with the model on its thread, or with null when it cannot be had. */
    fun run(ctx: Context, work: (E?) -> Unit) {
        val app = ctx.applicationContext
        thread.execute {
            // Also catches UnsatisfiedLinkError and a model this library cannot read.
            try { work(load(app)) } catch (t: Throwable) { broken(t); work(null) }
            stay()
        }
    }

    /** Lets go of the memory. */
    fun release() { thread.execute { leaving?.cancel(false); drop() } }

    /** Files were fetched again, or a test starts. */
    fun forgive() { trouble = ""; shortUntil = 0L }

    private fun load(ctx: Context): E? {
        model?.let { return it }
        if (!usable(ctx)) return null
        if (!roomFor(ctx)) { shortUntil = SystemClock.elapsedRealtime() + SHORT_MS; return null }
        return make(ctx).also { model = it }
    }

    /** Loading it must not push other apps, or TUC itself, out of memory. */
    private fun roomFor(ctx: Context): Boolean {
        val m = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return m.totalMem <= 0 || !m.lowMemory && m.availMem - m.threshold > needs
    }

    private fun drop() { model?.let { runCatching { free(it) } }; model = null }
    private fun stay() { leaving?.cancel(false); leaving = thread.schedule(::drop, IDLE_MIN, TimeUnit.MINUTES) }

    private fun broken(t: Throwable) {
        Log.e("TUC-ear", "ear", t)
        trouble = t.message?.take(120) ?: t.javaClass.simpleName
        drop()
    }

    private companion object {
        const val IDLE_MIN = 3L
        const val SHORT_MS = 60_000L
    }
}

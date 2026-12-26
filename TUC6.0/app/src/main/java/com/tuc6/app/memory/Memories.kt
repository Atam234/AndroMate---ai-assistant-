package com.tuc6.app.memory

import android.os.SystemClock
import android.util.AtomicFile
import com.tuc6.app.TucApp
import com.tuc6.app.chat.ChatLog
import com.tuc6.core.live.LiveResult
import com.tuc6.core.memory.Fact
import com.tuc6.core.memory.Memory
import java.io.File
import java.util.concurrent.Executors

/**
 * What Jarvis remembers about you, in a file of the app that no other app can read and that is in no
 * backup. It leaves the phone only as part of what you ask Gemini, and only while it is turned on.
 */
class Memories(private val app: TucApp) {
    private val file = AtomicFile(File(app.filesDir, "memory.json"))
    private val writer = Executors.newSingleThreadExecutor()

    @Volatile var all: Memory = runCatching { Memory.decode(file.readFully().decodeToString()) }.getOrDefault(Memory())
        private set

    var on: Boolean
        get() = app.settings.memoryOn
        set(v) { app.settings.memoryOn = v }

    /** For the AI; null when he is not to remember. */
    val told: String? get() = if (on) all.told() else null

    /** The last thing kept, for "forget that". */
    private var last: Pair<Fact, Long>? = null
    val latest: Fact? get() = last?.takeIf { SystemClock.elapsedRealtime() - it.second < LATELY_MS && it.first in all.facts }?.first

    @Synchronized fun keep(said: String): Memory.Kept = all.keep(said, System.currentTimeMillis()).also {
        if (it is Memory.Kept.Added) { set(it.memory); last = it.fact to SystemClock.elapsedRealtime() }
    }

    @Synchronized fun forget(facts: List<Fact>) = set(all.without(facts))
    @Synchronized fun clear() = set(Memory())

    /** Who "kapatid ko" is, if you ever said. */
    fun who(said: String): String? = if (on) all.who(said) else null

    /** Told in a Live talk. [words]: what you said there just now; it is written down a moment after it was said. Not on the main thread. */
    fun live(fact: String, words: () -> String): LiveResult {
        if (!on) return LiveResult("Not kept: their memory is turned off in Settings.")
        var fits = Memory.fit(fact, words())
        var waited = 0
        while (fits.isBlank() && waited < WORDS_MS) { Thread.sleep(100); waited += 100; fits = Memory.fit(fact, words()) }
        // It may have read it on the screen: only what you say yourself is about you.
        if (fits.isBlank()) return LiveResult("Not kept: they did not say that themselves.")
        return LiveResult(when (val r = keep(fits)) {
            is Memory.Kept.Added -> { app.chat.add(ChatLog.Who.SYSTEM, "✓ Remembered: ${r.fact.text}"); "Kept." }
            is Memory.Kept.Known -> "You know that already."
            Memory.Kept.Secret -> "Not kept: passwords, codes and card numbers are never remembered. Tell them so."
            Memory.Kept.Full -> "Not kept: the memory is full. They can clear some of it in Settings, MEMORY."
            Memory.Kept.Nothing -> "Not kept: there was nothing in it."
        }, quiet = true)
    }

    private fun set(m: Memory) {
        all = m
        writer.execute { runCatching { val o = file.startWrite(); try { o.write(m.encode().encodeToByteArray()); file.finishWrite(o) } catch (e: java.io.IOException) { file.failWrite(o) } } }
    }

    private companion object {
        const val LATELY_MS = 15 * 60_000L
        const val WORDS_MS = 1_500
    }
}

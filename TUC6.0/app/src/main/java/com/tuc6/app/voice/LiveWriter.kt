package com.tuc6.app.voice

import android.content.Context
import android.os.SystemClock
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.live.LiveLine
import com.tuc6.app.tuc
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.Lift
import com.tuc6.core.hear.Tape
import com.tuc6.core.live.HearingHints
import com.tuc6.core.live.LiveLadder
import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveWire
import com.tuc6.core.live.LiveWords
import com.tuc6.core.llm.GeminiModels

/**
 * Writes an order down while it is being said: the sound goes to Gemini's live speech-to-text as it
 * comes in, so the words are there when you stop, instead of a whole recording being sent only then.
 * The line opens at once; sound goes out only from the moment someone speaks. The tape keeps
 * everything, so a line that comes late, or breaks, loses nothing. [onWords] runs on the line's thread.
 */
internal class LiveWriter(private val ctx: Context, private val tape: Tape, /** The names to choose from, when a question about them is open. */ private val options: List<String>, private val onWords: (String) -> Unit) {
    val model = GeminiModels.writer(ctx.tuc.settings.geminiLiveModels)
    private val ladder = LiveLadder(listOf(model), levels[model] ?: LiveWire.Level.FULL)
    private val words = LiveWords(sentences = true)
    private var line: LiveLine? = null
    private var sent = -1
    private var lift = Lift()
    private var done: ((String?) -> Unit)? = null
    private var ending = false
    private var dead = false
    private var tries = 0
    /** When the words were last settled, in milliseconds. */
    private var settledAt = 0L
    private var changedAt = 0L

    /** The words so far. */
    val text: String get() = synchronized(this) { words.text }
    /** How long they have not changed, in milliseconds. */
    val stillMs: Long get() = synchronized(this) { now() - changedAt }

    init { tape.onMore = ::pump; open() }

    private fun open() = synchronized(this) {
        if (dead) return@synchronized
        val s = ctx.tuc.settings
        val hints = HearingHints(if (s.voiceLanguage.startsWith("en")) listOf("en-US", "fil-PH") else listOf("fil-PH", "en-US"), Hearing.vocabulary(options))
        line = LiveLine(GeminiSetup.server, s.brain.apiKey, LiveWire.write(model, hints, ladder.level), ::got, ::ended)
    }

    /** Sends what was said since the last time. Called for each piece of sound, and when the line is ready. */
    private fun pump() = synchronized(this) {
        val l = line ?: return@synchronized
        if (dead || !l.ready || !(tape.speaking || ending || sent >= 0)) return@synchronized
        if (sent < 0) sent = tape.from
        val pcm = tape.since(sent)
        if (pcm.isEmpty()) return@synchronized
        sent += pcm.size
        // A quiet voice, or a whisper, is lifted on its way.
        lift.most = Lift.mostIn(tape.roomDb)
        lift.process(pcm)
        for (i in pcm.indices step PIECE) l.send(LiveWire.sound(pcm.copyOfRange(i, minOf(i + PIECE, pcm.size))))
        if (ending) l.send(LiveWire.endOfSound())
    }

    private fun got(from: LiveLine, m: LiveMessage) {
        var tell: String? = null
        var last: ((String?) -> Unit)? = null
        synchronized(this) {
            if (from !== line || dead) return
            if (m.ready) { ladder.works(); levels[model] = ladder.level; pump() }
            val had = words.text
            m.interim?.let { words.open(it) }
            m.heard?.let { words.settle(it); settledAt = now() }
            if (m.interim != null || m.heard != null) tell = words.text
            if (words.text != had) changedAt = now()
            if (ending && (m.turnOver || m.heard != null && words.sure)) { last = done; done = null; tell = null }
        }
        tell?.let(onWords)
        last?.let { val t = text; close(); it(t) }
    }

    private fun ended(from: LiveLine, code: Int, reason: String, wasReady: Boolean) {
        var last: ((String?) -> Unit)? = null
        synchronized(this) {
            if (from !== line || dead) return
            val why = LiveLadder.why(code, reason, wasReady)
            // From the start of the order again: the tape has it all.
            sent = -1; words.clear(); lift = Lift()
            if (++tries < MOST_TRIES && ladder.next(why)) { open(); return }
            dead = true
            rest(why, reason)
            last = done; done = null
        }
        last?.invoke(null)
    }

    /** The order is over. [f] gets its words, or null when this way of hearing does not work now; on any thread. */
    fun finish(f: (String?) -> Unit) {
        val all = synchronized(this) {
            // Gemini noticed the end by itself: nothing was said after the words it settled.
            if (!dead && words.sure && settledAt >= now() - tape.quietMs) words.text
            else if (!dead) {
                done = f; ending = true
                val l = line
                if (l?.ready == true) { if (tape.since(maxOf(sent, 0)).isEmpty()) l.send(LiveWire.endOfSound()) else pump() }
                return
            } else null
        }
        close()
        f(all)
    }

    private fun now() = System.nanoTime() / 1_000_000

    fun close() { synchronized(this) { dead = true; tape.onMore = null; line?.close(); line = null; done = null } }

    companion object {
        private const val PIECE = 4096
        private const val MOST_TRIES = 4
        private const val HOUR = 3600_000L
        /** What each model accepted, so the next order starts right there. */
        private val levels = java.util.concurrent.ConcurrentHashMap<String, LiveWire.Level>()
        @Volatile private var badUntil = 0L
        /** Why it does not work now, for the settings screen. */
        @Volatile var trouble = ""; private set

        private fun rest(why: LiveLadder.Why, reason: String) {
            val ms = when (why) {
                LiveLadder.Why.NETWORK, LiveLadder.Why.WENT_SILENT -> 60_000L
                LiveLadder.Why.USED_UP -> 15 * 60_000L
                else -> 6 * HOUR
            }
            badUntil = SystemClock.elapsedRealtime() + ms
            trouble = if (why == LiveLadder.Why.USED_UP) "its free limit is used up for now" else reason.take(120).ifBlank { why.name.lowercase() }
        }
        fun forgive() { badUntil = 0L; trouble = ""; levels.clear() }

        fun usable(ctx: Context) = SystemClock.elapsedRealtime() >= badUntil && ctx.tuc.settings.geminiReady
    }
}

package com.tuc6.app.chat

import android.os.SystemClock
import com.tuc6.app.TucApp
import com.tuc6.core.talk.Handoff
import com.tuc6.core.talk.NoteTaker
import com.tuc6.core.talk.Notes
import com.tuc6.core.talk.Window
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Takes notes of a conversation when it gets long, while nobody waits: its older part is folded into
 * a page that goes along with every question from then on. One question to the quick model for some
 * twenty exchanges; when it cannot answer, what slid out of the window is told in short by the phone.
 */
class NoteKeeper(private val app: TucApp, private val onNoted: (Chat) -> Unit) {
    private val line = Executors.newSingleThreadExecutor { r -> Thread(r, "notes").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    @Volatile private var notBefore = 0L

    /** How full the window of [c] is; the gauge shows it. */
    fun measure(c: Chat) { line.execute { gauge(c, c.notes) } }

    private fun gauge(c: Chat, was: Notes) {
        val f = Window.fill(c.turns, c.notes)
        if (f != c.fill || was != c.notes) { c.fill = f; app.chat.refill(c) }
    }

    /** [c] has changed: its window is measured, and its oldest part folded into the notes when it is time. */
    fun look(c: Chat) {
        line.execute {
            gauge(c, c.notes)
            if (!app.settings.brainReady || SystemClock.elapsedRealtime() < notBefore || app.chat.state == ChatLog.State.THINKING || app.chat.state == ChatLog.State.ACTING) return@execute
            val due = NoteTaker.batch(Window.due(c.turns, c.notes))
            if (due.isEmpty()) return@execute
            val was = c.notes
            val taken = runCatching { app.brain().notes(was.text, due) }.getOrNull()
            if (taken == null) { notBefore = SystemClock.elapsedRealtime() + REST_MS; return@execute }
            if (c.empty) return@execute // deleted meanwhile
            c.notes = Notes(taken.text, due.last().id)
            if (taken.title.isNotBlank()) c.title = taken.title
            gauge(c, was)
            onNoted(c)
            look(c) // a very long one takes several goes
        }
    }

    companion object {
        private const val REST_MS = 5 * 60_000L
        private const val PATIENCE_S = 12L

        /** Notes on all of [c] up to now, by the AI if it answers soon, else by the phone. Not on the main thread. */
        fun whole(app: TucApp, c: Chat): NoteTaker.Taken {
            val turns = c.turns
            val since = turns.filter { it.id > c.notes.upTo }
            if (since.isNotEmpty() && app.settings.brainReady) {
                val one = Executors.newSingleThreadExecutor()
                try {
                    val asked: Future<NoteTaker.Taken?> = one.submit<NoteTaker.Taken?> { app.brain().notes(c.notes.text, since) }
                    runCatching { asked.get(PATIENCE_S, TimeUnit.SECONDS) }.getOrNull()?.let { return it.copy(title = c.title.ifBlank { it.title }) }
                } finally { one.shutdownNow() }
            }
            return NoteTaker.Taken(c.name, Handoff.rough(c.notes, turns))
        }
    }
}

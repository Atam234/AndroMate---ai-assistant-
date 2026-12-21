package com.tuc6.app.tour

import android.os.Handler
import android.os.Looper
import com.tuc6.app.voice.Voice
import com.tuc6.core.tour.Tour
import com.tuc6.core.tour.TourIntent

/**
 * Plays a "isa-isahin" tour: points at one thing, says its number, name and a line about it, then
 * moves on by itself once the sentence is said (or after a few seconds when muted). The user can
 * step back and forth, pause, or stop at any time. Main thread only.
 */
class TourPlayer(
    private val voice: Voice,
    private val render: (Tour) -> Unit,
    private val caption: (head: String, body: String) -> Unit,
    private val onEnd: (tour: Tour, completed: Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    /** Each step has its own number, so a late "done speaking" from an older step does nothing. */
    private var step = 0

    var tour: Tour? = null
        private set
    var speak = true
    var auto = true
        private set
    val running: Boolean get() = tour != null

    /** [intro] is said before the first item ("May lima akong nakita."). */
    fun start(t: Tour, intro: String = "") {
        stop(silent = true)
        tour = t
        show(intro)
    }

    fun next() { val t = tour ?: return; if (t.next()) show() else finish(completed = true) }
    fun previous() { val t = tour ?: return; t.previous(); show() }
    fun repeat() = show()
    fun jump(i: Int) { tour?.jump(i); show() }

    /** Pause stays on the current thing; play moves on again. */
    fun togglePause(): Boolean {
        auto = !auto
        if (auto) schedule(step, 300)
        return auto
    }

    fun command(c: TourIntent.Command) = when (c) {
        TourIntent.Command.NEXT -> next()
        TourIntent.Command.PREVIOUS -> previous()
        TourIntent.Command.REPEAT -> repeat()
        TourIntent.Command.STOP -> stop()
    }

    fun stop(silent: Boolean = false) {
        val t = tour ?: return
        tour = null
        step++
        main.removeCallbacksAndMessages(null)
        voice.stop()
        auto = true
        if (!silent) onEnd(t, false)
    }

    private fun show(intro: String = "") {
        val t = tour ?: return
        val mine = ++step
        main.removeCallbacksAndMessages(null)
        render(t)
        val item = t.current ?: return
        caption("ONE BY ONE ▸ ${t.index + 1}/${t.size}", item.label.uppercase() + if (item.info.isNotBlank()) "\n${item.info}" else "")
        val line = listOf(intro, t.speech()).filter { it.isNotBlank() }.joinToString(" ")
        if (speak) voice.say(line) { schedule(mine, AFTER_SPEECH_MS) }
        else { voice.stop(); schedule(mine, SILENT_MS + intro.length * 40L) }
    }

    private fun schedule(mine: Int, delayMs: Long) {
        main.postDelayed({ if (mine == step && auto && tour != null) next() }, delayMs)
    }

    private fun finish(completed: Boolean) {
        val t = tour ?: return
        tour = null
        step++
        main.removeCallbacksAndMessages(null)
        onEnd(t, completed)
    }

    companion object {
        const val AFTER_SPEECH_MS = 900L
        const val SILENT_MS = 3_500L
    }
}

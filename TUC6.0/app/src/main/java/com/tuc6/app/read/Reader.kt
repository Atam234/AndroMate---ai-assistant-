package com.tuc6.app.read

import android.os.Handler
import android.os.Looper
import com.tuc6.app.voice.Voice
import com.tuc6.core.read.ReadIntent
import com.tuc6.core.read.Reading

/**
 * Reads a long text aloud, one sentence after another, to its very end. It pauses when its name is
 * called and goes on by itself if nothing was asked; "back", "next", "again", "slower", "faster",
 * "pause", "continue" and "stop" work at any time. Main thread only.
 */
class Reader(
    private val voice: Voice,
    /** The sentence being read now (to show where it is). */
    private val show: (Reading.Line) -> Unit,
    private val caption: (head: String, body: String) -> Unit,
    private val onEnd: (Reading, completed: Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    /** Each sentence has its own number, so a late "done speaking" from an older one does nothing. */
    private var step = 0
    private var rate = 1f
    private var held = false
    private var filipino: Boolean? = null
    private var nextPage: ((asked: Boolean) -> Unit)? = null

    var reading: Reading? = null
        private set
    var paused = false
        private set
    val running: Boolean get() = reading != null

    /**
     * [nextPage] runs when every sentence so far has been read: it adds more and calls [goOn], calls
     * [finish], or [wait]s. Its argument says the user asked to go on.
     */
    fun start(r: Reading, nextPage: ((asked: Boolean) -> Unit)? = null) {
        stop(silent = true)
        reading = r; this.nextPage = nextPage
        say()
    }

    private fun say(asked: Boolean = false) {
        val r = reading ?: return
        val mine = ++step
        main.removeCallbacksAndMessages(null)
        val line = r.current
        if (line == null) { nextPage?.invoke(asked) ?: finish(); return }
        filipino = line.filipino ?: filipino
        show(line)
        caption("READING ▸ ${r.index + 1}/${r.size}", line.text)
        val then = { if (mine == step && !paused && reading === r) { r.next(); say() } }
        // No voice on this phone (yet): show the sentences at reading pace instead of racing through them.
        if (voice.ready) voice.say(line.text, filipino = filipino) { then() } else main.postDelayed({ then() }, 1200L + line.text.length * 55L)
    }

    fun command(c: ReadIntent.Command) {
        val r = reading ?: return
        held = false
        when (c) {
            ReadIntent.Command.NEXT -> { paused = false; r.next(); say(asked = true) }
            ReadIntent.Command.BACK -> { paused = false; r.back(); say() }
            ReadIntent.Command.AGAIN -> { paused = false; if (r.current == null) r.back(); say() }
            ReadIntent.Command.PAUSE -> pause()
            ReadIntent.Command.GO_ON -> { paused = false; say(asked = true) }
            ReadIntent.Command.STOP -> stop()
            ReadIntent.Command.SLOWER -> pace(0.82f)
            ReadIntent.Command.FASTER -> pace(1.22f)
        }
    }

    private fun pace(by: Float) { rate = (rate * by).coerceIn(0.5f, 2.2f); voice.pace(rate); paused = false; say() }

    private fun quiet() { paused = true; step++; main.removeCallbacksAndMessages(null); voice.hush() }

    private fun pause() {
        quiet()
        val r = reading ?: return
        caption("PAUSED ▸ ${(r.index + 1).coerceAtMost(r.size)}/${r.size}", "Say or type \"continue\", \"again\" or \"stop\".")
    }

    /** All read so far, and there is more: waits a while to be told to go on. */
    fun wait(head: String, body: String) {
        paused = true
        val mine = ++step
        caption(head, body)
        if (voice.ready) voice.say(body)
        main.postDelayed({ if (mine == step) finish() }, WAIT_MS)
    }

    /** More sentences were added (while paused they wait for "continue"). */
    fun goOn() { if (!paused) say() }

    /** The wake name was called: listen, do not talk. */
    fun hold() { if (running && !paused) { quiet(); held = true } }
    /** Nothing (or nothing about the reading) was asked: go on where it was. */
    fun unhold() { if (held && running) { held = false; paused = false; say() } }

    fun finish() = end(completed = true, silent = false)
    fun stop(silent: Boolean = false) = end(completed = false, silent)

    private fun end(completed: Boolean, silent: Boolean) {
        val r = reading ?: return
        reading = null; nextPage = null
        step++
        main.removeCallbacksAndMessages(null)
        if (!completed) voice.hush()
        if (rate != 1f) { rate = 1f; voice.pace(1f) }
        paused = false; held = false; filipino = null
        if (!silent) onEnd(r, completed)
    }

    private companion object { const val WAIT_MS = 45_000L }
}

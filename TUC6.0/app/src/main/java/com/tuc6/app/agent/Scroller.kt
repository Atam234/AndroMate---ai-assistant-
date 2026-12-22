package com.tuc6.app.agent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.SystemClock
import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.Motion
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.model.PlacedMark

/**
 * Scrolls as ordered ([Motion]), with no AI: a page, a little, to the end, until something shows, or
 * on and on. [stop] ends it before the next turn of the page, and what it reports is what happened.
 */
class Scroller(private val ctx: Context, private val service: () -> AccessibilityService?) {
    sealed class Ended {
        /** It went as far as ordered. */
        data object Done : Ended()
        /** The page has no more that way; [turns]: how often it did move before. */
        data class AtEnd(val turns: Int) : Ended()
        data class Found(val mark: PlacedMark) : Ended()
        data object NotFound : Ended()
        data object Stopped : Ended()
        /** The person's own finger was on the screen: it is theirs now. */
        data object Touched : Ended()
        data class Failed(val why: String) : Ended()
    }

    private class Run(@Volatile var motion: Motion) { @Volatile var stopped = false; @Volatile var touched = false; @Volatile var held = false }
    @Volatile private var run: Run? = null
    @Volatile private var turner: PageTurn? = null

    /** What it is doing now, or null. */
    val motion: Motion? get() = run?.takeIf { !it.stopped }?.motion
    /** A turn of the page may still be under way although it was told to stop. */
    val moving: Boolean get() = run != null

    /** Ends it; returns what it was doing, or null when it was doing nothing. */
    fun stop(): Motion? { val r = run ?: return null; if (r.stopped) return null; r.stopped = true; return r.motion }

    /** The person touched the screen themselves while it goes on by itself: it ends. */
    fun touched() { val r = run ?: return; if (turner?.touching == true) return; if (r.motion.far == Motion.Far.KEEP || r.motion.far == Motion.Far.END) r.touched = true }

    /** Turns round, or goes faster or slower, without starting over. False when it does not go on by itself now. */
    fun turn(m: Motion): Boolean { val r = run ?: return false; if (r.stopped || r.motion.far != Motion.Far.KEEP) return false; r.motion = m; r.held = false; return true }

    /** Waits while the person is speaking to TUC. */
    fun hold() { run?.held = true }
    fun unhold() { run?.held = false }

    /** Does it, and returns when it is over. [shows]: finds what is looked for on the screen. Off the main thread. */
    fun go(first: Motion, shows: (String) -> PlacedMark? = { null }): Ended {
        val r = Run(first)
        // The one before is told to stop, and has let go of the page before this one touches it.
        synchronized(this) { run?.stopped = true; run = r }
        return synchronized(page) { if (r.stopped) Ended.Stopped else turnPages(r, shows) }.also { synchronized(this) { if (run === r) run = null } }
    }
    private val page = Any()

    private fun turnPages(r: Run, shows: (String) -> PlacedMark?): Ended {
        try {
            val s = service()
            if (s == null && !Privileged.ready()) return Ended.Failed("To scroll I need TUC on in Accessibility, or Shizuku.")
            val pages = s?.let { PageTurn(it) }.also { turner = it }
            val began = SystemClock.elapsedRealtime()
            var turns = 0
            while (true) {
                if (r.stopped) return Ended.Stopped
                val m = r.motion
                if (m.until.isNotBlank()) shows(m.until)?.let { return Ended.Found(it) }
                val how = if (pages != null) pages.once(m.direction, m.far == Motion.Far.LITTLE) { r.stopped } else shell(m)
                if (r.stopped) return Ended.Stopped
                if (r.touched || how == PageTurn.Turned.TOUCHED) return Ended.Touched
                if (how == PageTurn.Turned.END && r.motion.direction == m.direction) {
                    if (m.until.isNotBlank()) return shows(m.until)?.let { Ended.Found(it) } ?: Ended.NotFound
                    return Ended.AtEnd(turns)
                }
                turns++
                val left = when (r.motion.far) {
                    Motion.Far.LITTLE, Motion.Far.PAGE -> r.motion.times - turns
                    Motion.Far.END -> if (pages == null) SHELL_END - turns else MOST - turns
                    Motion.Far.KEEP -> MOST - turns
                }
                if (left <= 0 || SystemClock.elapsedRealtime() - began > LONGEST_MS) return if (r.motion.until.isNotBlank()) Ended.NotFound else Ended.Done
                rest(r)
            }
        } catch (e: IllegalStateException) {
            return Ended.Failed("The phone did not let me scroll: ${e.message}")
        }
    }

    /** Between two pages: time to look at it when it goes on by itself, hardly any when it goes somewhere. */
    private fun rest(r: Run) {
        val began = SystemClock.elapsedRealtime()
        while (!r.stopped && !r.touched) {
            val m = r.motion
            val wait = when {
                m.far != Motion.Far.KEEP -> 60L
                m.until.isNotBlank() -> 80L
                else -> when (m.pace) { Motion.Pace.SLOW -> 4500L; Motion.Pace.NORMAL -> 2400L; Motion.Pace.FAST -> 900L }
            }
            if (!r.held && SystemClock.elapsedRealtime() - began >= wait) return
            if (SystemClock.elapsedRealtime() - began > HELD_MS) r.held = false
            val was = m
            Thread.sleep(40)
            if (r.motion.direction != was.direction) return // turned round: at once
        }
    }

    /** Through Shizuku or root: a swipe, and there is no telling where the page ends. */
    private fun shell(m: Motion): PageTurn.Turned {
        val (from, to) = PageTurn.path(m.direction, m.far == Motion.Far.LITTLE, ctx.resources.displayMetrics.let { it.widthPixels.toFloat() to it.heightPixels.toFloat() })
        val (code, out) = Privileged.run(ShellCommands.swipe(from, to, if (m.far == Motion.Far.LITTLE) 600 else 320))
        check(code == 0) { out.ifBlank { "refused" }.take(160) }
        return PageTurn.Turned.MOVED
    }

    companion object {
        /** Nothing goes on for ever. */
        private const val MOST = 400
        private const val SHELL_END = 15
        private const val LONGEST_MS = 15 * 60_000L
        /** Longest wait for an order that never came. */
        private const val HELD_MS = 20_000L

        /** What to tell the user, or "" when the page itself shows it. [m]: what was ordered. */
        fun tell(m: Motion, e: Ended): String = when (e) {
            Ended.Done -> ""
            is Ended.AtEnd -> when (m.direction) {
                Direction.UP -> if (e.turns == 0) "This is already the top." else if (m.far == Motion.Far.PAGE) "" else "This is the top."
                Direction.DOWN -> if (e.turns == 0) "There is nothing more below." else if (m.far == Motion.Far.PAGE) "" else "This is the end."
                else -> if (e.turns == 0) "It does not go further ${m.direction.name.lowercase()}." else ""
            }
            is Ended.Found -> "Here is ${e.mark.label}."
            Ended.NotFound -> "I scrolled ${m.direction.name.lowercase()} to the end and did not find \"${m.until}\"."
            Ended.Stopped -> "Stopped."
            Ended.Touched -> "I stopped scrolling: you touched the screen."
            is Ended.Failed -> e.why
        }
    }
}

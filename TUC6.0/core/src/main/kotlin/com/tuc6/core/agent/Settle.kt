package com.tuc6.core.agent

import com.tuc6.core.model.UiElement

/**
 * Knowing when the screen has reacted to a tap and stopped moving, so the agent looks again at
 * once instead of after a fixed nap: nus-companion's settle.js (ScreenWatcher, settleSignature)
 * on Android's accessibility tree. The tree is read in a few milliseconds and needs no screenshot.
 */
object Settle {
    /**
     * The screen reduced to what matters for "has it settled": each control's type, its name with
     * digits masked (clocks, counters, "2 min ago") and its position snapped to a grid (a nudge
     * of a few pixels is not a new screen). Sorted, so order changes do not count.
     */
    fun signature(elements: List<UiElement>, grid: Float = 24f): String = elements
        .filter { it.kind == UiElement.Kind.NODE }
        .map { e ->
            val name = e.text.replace(Regex("\\d+"), "#").trim().lowercase()
            "${e.role}|$name|${(e.bounds.x / grid).toInt()},${(e.bounds.y / grid).toInt()}"
        }
        .sorted()
        .joinToString("\n")

    /** How the wait ended. [changed]: the screen moved away from before; [settled]: it then held still. */
    data class Result(val changed: Boolean, val settled: Boolean, val ms: Long, val looks: Int)

    /**
     * Waits until the screen has moved away from [baseline] and then holds still for one look, or
     * until [capMs]. A screen that has not moved at all by [giveUpMs] is reported unchanged at once
     * (a switch that flips, a tap that does nothing), instead of waiting out the cap.
     */
    class Watcher(
        private val grab: () -> String?,
        private val now: () -> Long = System::currentTimeMillis,
        private val sleep: (Long) -> Unit = { Thread.sleep(it) },
        private val intervalMs: Long = 120,
        private val capMs: Long = 1500,
        private val giveUpMs: Long = 500,
    ) {
        fun waitAfter(baseline: String?, stale: () -> Boolean = { false }): Result {
            val t0 = now()
            var base = baseline
            var previous = baseline
            var moved = false
            var looks = 0
            while (now() - t0 < capMs) {
                if (stale()) return Result(moved, false, now() - t0, looks)
                if (!moved && looks > 0 && now() - t0 >= giveUpMs) return Result(false, true, now() - t0, looks)
                sleep(intervalMs)
                val sig = grab() ?: continue
                looks++
                if (base == null) { base = sig; previous = sig; continue }
                if (!moved && sig != base) moved = true
                else if (moved && sig == previous) return Result(true, true, now() - t0, looks)
                previous = sig
            }
            return Result(moved, false, now() - t0, looks)
        }
    }
}

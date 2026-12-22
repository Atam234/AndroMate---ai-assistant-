package com.tuc6.core.snap

import com.tuc6.core.agent.Direction
import com.tuc6.core.model.UiElement
import kotlin.math.abs

/**
 * Which way did the page go? Compares where the same words were before and are now. Bars that stay
 * where they are do not count, so what is left is the page itself.
 */
object Drift {
    /** How far, in pixels, something must have moved to count. */
    private const val LEAST = 8f

    /** What came into view: UP when the words moved down. Null when nothing that can be recognised moved. */
    fun of(before: List<UiElement>, after: List<UiElement>): Direction? {
        fun once(l: List<UiElement>) = l.filter { it.kind == UiElement.Kind.NODE && it.text.isNotBlank() }.groupBy { it.role to it.text }.filter { it.value.size == 1 }.mapValues { it.value[0].bounds.center }
        val now = once(after)
        val moves = once(before).mapNotNull { (k, a) -> now[k]?.let { b -> (b.x - a.x) to (b.y - a.y) } }.filter { abs(it.first) > LEAST || abs(it.second) > LEAST }
        val (dx, dy) = Follow.median(moves) ?: return null
        return if (abs(dy) >= abs(dx)) { if (dy > 0) Direction.UP else Direction.DOWN } else if (dx > 0) Direction.LEFT else Direction.RIGHT
    }

    /**
     * Did the page move at all? A clock that ticks or a counter that counts is no movement: either
     * something known is elsewhere now, or a good part of what is shown is new.
     */
    fun moved(before: List<UiElement>, after: List<UiElement>): Boolean {
        if (of(before, after) != null) return true
        val was = before.filter { it.text.isNotBlank() }.map { it.text }.toSet()
        val now = after.filter { it.text.isNotBlank() }.map { it.text }.toSet()
        if (was.isEmpty() || now.isEmpty()) return was.size != now.size
        return (now - was).size >= maxOf(2, now.size / 5)
    }

    /** Exactly where everything is, to see when it holds still. */
    fun still(elements: List<UiElement>): String = elements.joinToString("\n") { "${it.text}|${it.bounds.x.toInt()},${it.bounds.y.toInt()}" }
}

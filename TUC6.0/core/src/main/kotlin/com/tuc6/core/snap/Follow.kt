package com.tuc6.core.snap

import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlin.math.hypot

/**
 * Keeping an arrow on its target while the screen moves: bigarrow's Follower, which re-reads the
 * element the arrow points at and moves the arrow with it, and its ClickWatcher, which lets the
 * arrow go once the human clicks what it points at.
 *
 * Every rectangle here is in the same pixels (the service uses screen pixels).
 */
object Follow {
    /** The control a mark sits on: found again later by its name and kind, not by where it was. */
    data class Anchor(val text: String, val role: String, val rect: Rect)

    /** The named control under [mark], or null when the mark is on pixels only (OCR, a guess). */
    fun anchor(mark: Rect, elements: List<UiElement>): Anchor? {
        val best = elements.asSequence()
            .filter { it.kind == UiElement.Kind.NODE && it.text.isNotBlank() }
            .map { it to score(mark, it.bounds) }
            .filter { it.second > 0f }
            .maxByOrNull { it.second } ?: return null
        val e = best.first
        return Anchor(e.text, e.role, e.bounds)
    }

    /** How well [b] is the thing [mark] points at: overlap, or the mark's centre inside a control of similar size. */
    private fun score(mark: Rect, b: Rect): Float {
        val iou = mark.iou(b)
        if (iou >= 0.35f) return iou
        val similar = b.area in mark.area / 4f..mark.area * 4f
        return if (similar && b.contains(mark.center)) 0.3f else 0f
    }

    /**
     * Where [anchor] is now: the control with the same name and kind nearest to where it was.
     * Null when it is gone (scrolled away, another app came up).
     */
    fun find(anchor: Anchor, elements: List<UiElement>): Rect? {
        val from = anchor.rect.center
        return elements.asSequence()
            .filter { it.kind == UiElement.Kind.NODE && it.text == anchor.text && it.role == anchor.role }
            .map { it.bounds }
            .minByOrNull { hypot(it.center.x - from.x, it.center.y - from.y) }
    }

    /**
     * How the page moved round [mark], for a mark on pixels only (a picture, a guess): the named
     * things nearest to it, found again. Null when they are gone, and the mark's place with them.
     */
    fun near(mark: Rect, then: List<UiElement>, now: List<UiElement>): Pair<Float, Float>? {
        val once = then.filter { it.kind == UiElement.Kind.NODE && it.text.isNotBlank() }.groupBy { it.text to it.role }.filter { it.value.size == 1 }.values.map { it[0] }
        val nearest = once.sortedBy { hypot(it.bounds.center.x - mark.center.x, it.bounds.center.y - mark.center.y) }.take(NEIGHBOURS)
        val moves = nearest.mapNotNull { e -> find(Anchor(e.text, e.role, e.bounds), now)?.let { shift(e.bounds, it) } }
        return if (moves.size * 2 >= nearest.size) median(moves) else null
    }
    private const val NEIGHBOURS = 6

    /** Too few names on the page to tell whether it moved (a game, a picture). */
    fun blind(elements: List<UiElement>): Boolean = elements.count { it.kind == UiElement.Kind.NODE && it.text.isNotBlank() } < 3

    /** How far the anchor moved, as (dx, dy). */
    fun shift(was: Rect, now: Rect): Pair<Float, Float> = (now.center.x - was.center.x) to (now.center.y - was.center.y)

    /** The middle of the shifts seen, for marks with no anchor of their own: the page moved, so they did too. */
    fun median(shifts: List<Pair<Float, Float>>): Pair<Float, Float>? {
        if (shifts.isEmpty()) return null
        val xs = shifts.map { it.first }.sorted(); val ys = shifts.map { it.second }.sorted()
        return xs[xs.size / 2] to ys[ys.size / 2]
    }

    /**
     * Which mark the human just tapped, given the tapped control's bounds: the tap landed on the mark,
     * or the mark sits inside what was tapped (a list row around its label). -1 when none.
     */
    fun tapped(tap: Rect, marks: List<Rect>, screen: Rect? = null): Int {
        if (tap.area <= 0f) return -1
        // Some apps report a tap anywhere as a tap on the whole page: that says nothing about the mark.
        if (screen != null && tap.area > screen.area / 4f) return -1
        return marks.indices
            .filter { i -> tap.contains(marks[i].center) || marks[i].contains(tap.center) }
            .minByOrNull { i -> marks[i].area }
            ?: -1
    }
}

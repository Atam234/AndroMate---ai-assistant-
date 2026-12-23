package com.tuc6.core.snap

import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.MarkTarget
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.RawMark
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlin.math.max
import kotlin.math.min

/**
 * Puts a model's mark on something real. The rule comes from Nus: a mark is worth drawing when it
 * lands on something the system itself reports (an accessibility node, an OCR word, a detected
 * object), not where a model guessed. A box or point near such a thing is moved onto it; one with
 * nothing under it is drawn as "about here"; an underline is never drawn on a guess.
 */
class Snapper(
    private val wordThreshold: Float = 0.6f,
    private val snapIou: Float = 0.45f,
) {
    /** The mark in frame pixels, or null when it cannot be placed honestly. */
    fun place(mark: RawMark, frame: Frame): PlacedMark? {
        // In the camera nothing else knows where things end: the box the model drew round it is the thing.
        (mark.target as? MarkTarget.Place)?.takeIf { frame.source == FrameSource.CAMERA && !it.rect.isPoint }?.let { t ->
            val r = t.rect.toPixels(frame.width, frame.height).clampTo(frame.bounds)
            return if (r.w < MIN_SIDE_PX || r.h < MIN_SIDE_PX) null else PlacedMark(mark.shape, r, mark.label, Certainty.CONFIRMED, note = mark.note)
        }
        val first = locate(mark.target, mark.shape, frame) ?: return null
        val to = mark.to?.let { locate(it, MarkShape.CIRCLE, frame) ?: return null }
        if (!sizeOk(mark.shape, first.rect, frame)) return null
        val label = mark.label.ifBlank { first.element?.text.orEmpty() }
        return PlacedMark(mark.shape, first.rect, label, first.certainty, to?.rect, mark.note, first.element?.id)
    }

    private data class Hit(val rect: Rect, val certainty: Certainty, val element: UiElement?)

    private fun locate(t: MarkTarget, shape: MarkShape, frame: Frame): Hit? = when (t) {
        is MarkTarget.ElementId -> frame.elements.firstOrNull { it.id == t.id }?.let { Hit(it.bounds, Certainty.CONFIRMED, it) }
        is MarkTarget.Words -> byWords(t.text, shape, frame)?.let { Hit(it.bounds, Certainty.CONFIRMED, it) }
        is MarkTarget.Place -> byPlace(t, shape, frame)
        is MarkTarget.Describe -> null
    }

    /** The on-screen text that best answers [text]; ties go to tappable, then smaller things. */
    fun byWords(text: String, shape: MarkShape, frame: Frame): UiElement? {
        val pool = if (shape == MarkShape.UNDERLINE) frame.elements.filter { it.kind != UiElement.Kind.OBJECT } else frame.elements
        return pool.asSequence()
            .map { it to TextMatch.score(text, it.text) }
            .filter { it.second >= wordThreshold }
            .sortedWith(
                compareByDescending<Pair<UiElement, Float>> { it.second }
                    .thenByDescending { it.first.clickable && shape != MarkShape.UNDERLINE }
                    .thenBy { it.first.bounds.area },
            )
            .firstOrNull()?.first
    }

    private fun byPlace(t: MarkTarget.Place, shape: MarkShape, frame: Frame): Hit? {
        val px = t.rect.toPixels(frame.width, frame.height)
        if (t.rect.isPoint) return byPoint(px.center, t.label, shape, frame)
        if (t.label.isNotBlank()) byWords(t.label, shape, frame)?.takeIf { near(it.bounds, px, frame) }?.let {
            return Hit(it.bounds, Certainty.CONFIRMED, it)
        }
        frame.elements.maxByOrNull { it.bounds.iou(px) }?.takeIf { it.bounds.iou(px) >= snapIou }?.let {
            return Hit(it.bounds, Certainty.CONFIRMED, it)
        }
        if (shape == MarkShape.UNDERLINE || shape == MarkShape.WRONG || shape == MarkShape.RIGHT) return null
        return Hit(px.clampTo(frame.bounds), Certainty.APPROXIMATE, null)
    }

    /**
     * A point (UGround's answer) goes to the smallest tappable thing under it, then the smallest
     * anything under it, else a small ring around the point itself.
     */
    private fun byPoint(p: com.tuc6.core.model.Pt, label: String, shape: MarkShape, frame: Frame): Hit? {
        val maxArea = frame.bounds.area * 0.25f
        val under = frame.elements.filter { it.bounds.contains(p) && it.bounds.area in 1f..maxArea }
        val pick = under.filter { it.clickable }.minByOrNull { it.bounds.area } ?: under.minByOrNull { it.bounds.area }
        if (pick != null) return Hit(pick.bounds, Certainty.CONFIRMED, pick)
        if (label.isNotBlank()) byWords(label, shape, frame)?.takeIf { near(it.bounds, Rect.around(p, 1f), frame) }?.let {
            return Hit(it.bounds, Certainty.CONFIRMED, it)
        }
        if (shape == MarkShape.UNDERLINE) return null
        val half = max(18f, min(frame.width, frame.height) * 0.045f)
        return Hit(Rect.around(p, half).clampTo(frame.bounds), Certainty.APPROXIMATE, null)
    }

    /** Within reach of what the model asked for: a frame of words may not wander across the screen. */
    private fun near(found: Rect, asked: Rect, frame: Frame): Boolean {
        val reach = min(frame.width, frame.height) * 0.08f
        return Rect(asked.x - reach, asked.y - reach, asked.w + 2 * reach, asked.h + 2 * reach).contains(found.center)
    }

    private fun sizeOk(shape: MarkShape, r: Rect, frame: Frame): Boolean {
        if (r.w < MIN_SIDE_PX || r.h < MIN_SIDE_PX) return false
        val share = r.area / frame.bounds.area
        return share <= (MAX_AREA[shape] ?: 0.6f)
    }

    companion object {
        const val MIN_SIDE_PX = 6f
        /** Share of the frame a mark may cover (Nus marks.js): more than this is scribble. */
        val MAX_AREA = mapOf(
            MarkShape.UNDERLINE to 0.2f, MarkShape.CIRCLE to 0.3f, MarkShape.ARROW to 0.4f,
            MarkShape.BOX to 0.7f, MarkShape.LINK to 0.3f, MarkShape.WRONG to 0.2f, MarkShape.RIGHT to 0.2f,
        )
    }
}

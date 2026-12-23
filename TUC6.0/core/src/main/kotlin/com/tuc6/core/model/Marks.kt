package com.tuc6.core.model

/** The marks TUC can draw, after Nus' marks and bigarrow's arrow with a sign. */
enum class MarkShape { ARROW, CIRCLE, BOX, UNDERLINE, LINK, WRONG, RIGHT;
    companion object {
        fun parse(s: String): MarkShape? = when (s.trim().uppercase()) {
            "ARROW", "POINT", "TAP", "CLICK" -> ARROW
            "CIRCLE", "RING" -> CIRCLE
            "BOX", "RECT", "FRAME" -> BOX
            "UNDERLINE" -> UNDERLINE
            "LINK" -> LINK
            "WRONG" -> WRONG
            "RIGHT", "TICK" -> RIGHT
            else -> null
        }
    }
}

/** What the model asked to mark, before it is placed on anything real. */
sealed interface MarkTarget {
    /** An id from the numbered element list sent with the picture. */
    data class ElementId(val id: Int) : MarkTarget
    /** Words that are on the screen (a button label, a line of text). */
    data class Words(val text: String) : MarkTarget
    /** A place given by the model, in frame fractions; [label] says what it is. */
    data class Place(val rect: NormRect, val label: String) : MarkTarget
    /** A description only; a grounding model (UGround) has to find it. */
    data class Describe(val description: String) : MarkTarget
}

data class RawMark(
    val shape: MarkShape,
    val target: MarkTarget,
    val label: String = "",
    /** For LINK ("ARROW from -> to" in Nus): the second end. */
    val to: MarkTarget? = null,
    /** WRONG: the fix written beside the mistake. */
    val note: String = "",
)

/** How sure TUC is that a mark lands on the thing. */
enum class Certainty {
    /** Snapped onto an accessibility node, an OCR word or a detected object, or boxed by the model in the camera view. */
    CONFIRMED,
    /** Only the model's own coordinates: drawn wider and lighter, "about here". */
    APPROXIMATE,
}

/** A mark placed in frame pixels, ready for the overlay. */
data class PlacedMark(
    val shape: MarkShape,
    val rect: Rect,
    val label: String,
    val certainty: Certainty,
    val to: Rect? = null,
    val note: String = "",
    val elementId: Int? = null,
)

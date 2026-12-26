package com.tuc6.core.snap

import com.tuc6.core.model.Pt
import com.tuc6.core.model.Rect
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Where the chat head rests: against one side of the screen, part of the way down. Kept as a side and a
 * fraction, so that it is still at a good place when the phone is turned round.
 */
data class HeadSpot(val right: Boolean = true, val down: Float = 0.36f) {
    /** Its top left corner, for a head [size] wide. [room]: the screen without the bars. [tucked]: how much of it is past the edge. */
    fun at(room: Rect, size: Float, tucked: Float = 0f): Pt =
        Pt(if (right) room.x + room.w - size + tucked else room.x - tucked, room.y + (room.h - size).coerceAtLeast(0f) * down.coerceIn(0f, 1f))

    /** The nearest spot where the head covers none of [targets]. This one when it does not, or when every place is taken. */
    fun clearOf(targets: List<Rect>, room: Rect, size: Float, gap: Float): HeadSpot {
        fun free(s: HeadSpot): Boolean { val p = s.at(room, size); return targets.none { it.intersect(Rect(p.x - gap, p.y - gap, size + 2 * gap, size + 2 * gap)) != null } }
        if (targets.isEmpty() || free(this)) return this
        val steps = (0..STEPS).map { it / STEPS.toFloat() }
        // Along its own side when that is near, else straight across.
        fun far(s: HeadSpot) = abs(s.down - down) * room.h + if (s.right == right) 0f else 3 * size
        return (steps.map { copy(down = it) } + steps.map { HeadSpot(!right, it) } + copy(right = !right)).filter(::free).minByOrNull(::far) ?: this
    }

    companion object {
        private const val STEPS = 24
        /** How far a thrown head flies on, in seconds of its speed. */
        private const val FLIES = 0.12f

        /** Let go with its centre at ([x], [y]), moving ([vx], [vy]) pixels a second: against the side it is nearer to or was thrown at. */
        fun dropped(x: Float, y: Float, vx: Float, vy: Float, room: Rect, size: Float): HeadSpot {
            val free = (room.h - size).coerceAtLeast(1f)
            return HeadSpot(x + vx * FLIES > room.x + room.w / 2, ((y + vy * FLIES - size / 2 - room.y) / free).coerceIn(0f, 1f))
        }

        /** Held over the cross that turns it off. */
        fun over(x: Float, y: Float, cross: Pt, reach: Float) = hypot(x - cross.x, y - cross.y) <= reach
    }
}

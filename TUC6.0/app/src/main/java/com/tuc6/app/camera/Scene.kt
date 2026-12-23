package com.tuc6.app.camera

import android.graphics.Bitmap
import com.tuc6.app.overlay.MarkView.Sight
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.vision.Aim
import com.tuc6.core.vision.Picture
import com.tuc6.core.vision.SceneTracker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * What the camera sees, and the marks that are on it. Every picture goes through [picture]; a
 * question takes one of them away with it ([shot]), and its answer comes back to that same picture
 * ([show]), from where [SceneTracker] has followed the view to now.
 */
class Scene(
    /** The marks where they are now, in pixels of the camera picture, and which of them can be seen. Called for every picture. */
    private val moved: (List<PlacedMark>, List<Sight>) -> Unit,
) {
    /** One picture that is being asked about. Give it back with [done]. */
    class Shot(val picture: Bitmap, val key: SceneTracker.Key?)

    private val tracker = SceneTracker()
    private val lock = Any()
    private var marks: List<PlacedMark> = emptyList()
    private val waiting = ConcurrentLinkedQueue<CompletableDeferred<Shot>>()
    private var lastAt = 0L
    private var latestAt = 0L
    @Volatile var latest: Bitmap? = null; private set
    /** Size of the camera's upright picture. */
    @Volatile var width = 0; private set
    @Volatile var height = 0; private set
    /** Somebody looks at [latest] all the time (Live), so it is kept fresh. */
    @Volatile var watching = false

    /** Is the next picture worth unpacking? With nothing to follow, a few a second are enough. */
    fun wants(now: Long) = waiting.isNotEmpty() || tracker.busy || now - lastAt >= IDLE_MS

    /** The next picture: its pixels as [Picture.fromRgba] takes them, and [bitmap] to unpack it whole when somebody needs it. */
    fun picture(px: ByteArray, row: Int, w: Int, h: Int, turn: Int, aim: Aim?, now: Long, bitmap: () -> Bitmap) {
        lastAt = now
        val lying = turn == 90 || turn == 270
        width = if (lying) h else w; height = if (lying) w else h
        val p = Picture.fromRgba(px, row, w, h, turn)
        val seen: List<SceneTracker.Seen>; val m: List<PlacedMark>
        synchronized(lock) { seen = tracker.next(p, aim); m = marks }
        if (waiting.isNotEmpty() || latest == null || (watching && now - latestAt > FRESH_MS)) { latest = bitmap(); latestAt = now }
        while (true) { val one = waiting.poll() ?: break; one.complete(Shot(latest!!, tracker.mark())) }
        if (m.isNotEmpty()) tell(m, seen)
    }

    /** The very next picture; null when the camera gives none. */
    suspend fun shot(): Shot? {
        val one = CompletableDeferred<Shot>()
        waiting += one
        return withTimeoutOrNull(NO_PICTURE_MS) { one.await() }.also { if (it == null) waiting.remove(one) }
    }
    fun done(shot: Shot?) = tracker.release(shot?.key)

    /** Puts [list], places in the picture of [shot], where those things are by now. [more]: beside what is marked already. */
    fun show(list: List<PlacedMark>, shot: Shot, more: Boolean = false) {
        val key = shot.key ?: return
        val w = shot.picture.width.toFloat(); val h = shot.picture.height.toFloat()
        synchronized(lock) {
            val seen = tracker.pin(key, list.map { Rect(it.rect.x / w, it.rect.y / h, it.rect.w / w, it.rect.h / h) }, more)
            marks = (if (more) marks else emptyList()) + list
            tell(marks, seen)
        }
    }

    fun clear() = synchronized(lock) { marks = emptyList(); tracker.clear() }
    val showing: Boolean get() = marks.isNotEmpty()

    private fun tell(m: List<PlacedMark>, seen: List<SceneTracker.Seen>) {
        if (seen.size != m.size) return
        moved(m.mapIndexed { i, one ->
            val r = seen[i].rect.let { Rect(it.x * width, it.y * height, it.w * width, it.h * height) }
            val dx = r.center.x - one.rect.center.x; val dy = r.center.y - one.rect.center.y
            one.copy(rect = r, to = one.to?.let { it.copy(x = it.x + dx, y = it.y + dy) })
        }, seen.map { when (it.state) { SceneTracker.State.SEEN -> Sight.SEEN; SceneTracker.State.AWAY -> Sight.AWAY; else -> Sight.LOST } })
    }

    private companion object {
        const val IDLE_MS = 180L
        const val FRESH_MS = 400L
        const val NO_PICTURE_MS = 2_500L
    }
}

package com.tuc6.app.chat

import android.graphics.Bitmap
import com.tuc6.app.TucApp
import com.tuc6.app.vision.OnDeviceEyes
import com.tuc6.app.web.Pictures
import com.tuc6.core.model.UiElement
import com.tuc6.core.web.Aim
import com.tuc6.core.web.Card
import com.tuc6.core.web.Draw
import com.tuc6.core.web.Lesson
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Pic
import com.tuc6.core.web.Study
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Turns an answer with picture tags ([Lesson]) into one that teaches on the pictures themselves. The
 * words can be read meanwhile; each picture comes when it is ready:
 *
 * 1. a step for which the first search had no picture gets a search of its own, already while the
 *    answer is being written;
 * 2. all of them are looked at once more, larger: does it show that, and where are the things to
 *    point at ([Aim])? The phone's own text reader checks the places of written words;
 * 3. what still has no picture is drawn ([Draw]).
 */
class Lessons(private val app: TucApp) {
    private val crew = ThreadPoolExecutor(6, 6, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "tuc-lesson").apply { isDaemon = true } }
        // An answer that is stopped while it is written never comes to [fill].
        .apply { allowCoreThreadTimeOut(true) }
    private val looked = ConcurrentHashMap<String, Future<List<Pic>>>()

    /** What is written so far: a picture that is wanted and not there is looked for right away. */
    fun foresee(l: LookUp, soFar: String, count: Int) { for (w in Lesson.wants(soFar, count)) if (w.pic < 0) look(l, w) }

    private fun look(l: LookUp, w: Lesson.Want): Future<List<Pic>>? {
        // A step the AI said nothing about finds nothing useful by its words alone.
        if (w.scene.isBlank()) return null
        val words = Lesson.search(w)
        val q = words.firstOrNull() ?: return null
        looked[q]?.let { return it }
        if (looked.size >= Lesson.MOST_DRAWN) return null
        return crew.submit<List<Pic>> { runCatching { Study(app.web).show(LookUp(q, how = l.how, real = l.real, more = words.drop(1))) }.getOrDefault(emptyList()).also { app.pictures.warm(it.take(CHOICE)) } }.also { looked[q] = it }
    }

    /** A picture that may go with the words at [i]; [own]: the one the answer named. */
    private class Try(val i: Int, val pic: Pic, val own: Boolean) { var image: Bitmap? = null; var seen: Aim.Seen? = null }

    /** Fills the pictures of [text]; [show] gets all of them again whenever one more is ready. */
    suspend fun fill(l: LookUp, goal: String, text: String, pics: List<Pic>, show: (List<Card>) -> Unit) = withContext(Dispatchers.IO) {
        try {
            val wants = Lesson.wants(text, pics.size)
            if (wants.isEmpty()) return@withContext
            val teach = l.how.isNotBlank() || l.explain
            val cards = wants.map { Card(pics.getOrNull(it.pic) ?: Pic("")) }.toMutableList()
            fun put(i: Int, c: Card) = synchronized(cards) { cards[i] = c; show(cards.toList()) }
            show(cards.toList())
            if (teach) wants.forEach { if (it.pic < 0) look(l, it) }

            val used = wants.mapNotNull { pics.getOrNull(it.pic)?.url }.toMutableSet()
            val until = System.currentTimeMillis() + SEARCH_MS
            val tries = wants.withIndex().filter { it.value.pic >= 0 }.map { (i, w) -> Try(i, pics[w.pic], own = true) } +
                if (!teach) emptyList() else wants.withIndex().filter { it.value.pic < 0 }.flatMap { (i, w) ->
                    val f = look(l, w)
                    runCatching { f?.get((until - System.currentTimeMillis()).coerceAtLeast(1), TimeUnit.MILLISECONDS) }.getOrNull().orEmpty().filter { used.add(it.url) }.take(CHOICE).map { Try(i, it, own = false) }
                }
            ensureActive()
            fetch(tries)
            // Not everything at once on one sheet: each must be large enough to find a button on it.
            coroutineScope {
                tries.filter { it.image != null }.take(2 * Pictures.BOARD).chunked(Pictures.BOARD).map { some -> async { look(some, wants) } }.awaitAll()
            }
            ensureActive()
            val open = mutableListOf<Int>()
            for (i in wants.indices) {
                val best = tries.filter { it.i == i && it.image != null }.filter { t ->
                    // Asked to see pictures, they get those the answer chose; elsewhere one that does not show it only confuses.
                    if (t.own) l.pictures || t.seen?.fits != false else t.seen?.fits == true
                }.maxByOrNull { t -> (t.seen?.spots?.count { it.placed } ?: 0) * 2 + if (t.own) 1 else 0 }
                if (best == null) { open += i; continue }
                val spots = best.seen?.spots ?: wants[i].spots
                put(i, Card(best.pic, if (spots.isEmpty()) spots else Aim.byText(spots, words(best.image!!), best.image!!.width, best.image!!.height), Card.State.DONE))
            }
            val draw = if (teach) open.take(Lesson.MOST_DRAWN) else emptyList()
            for (i in open - draw.toSet()) put(i, Card(state = Card.State.NONE))
            for (i in draw) put(i, Card(state = Card.State.DRAWING))
            ensureActive()
            coroutineScope {
                draw.chunked(AT_ONCE).map { some -> async {
                    val asks = some.map { i -> wants[i].let { Draw.Ask(i + 1, it.words, it.scene, it.spots) } }
                    val done = HashSet<Int>()
                    runCatching { app.brain().draw(goal, asks) { n, c -> if (app.pictures.get(c.pic, Pictures.WIDE) != null && done.add(n - 1)) put(n - 1, c) } }
                    for (i in some) if (i !in done) put(i, Card(state = Card.State.NONE))
                } }.awaitAll()
            }
            Unit
        } finally { crew.shutdownNow() }
    }

    private fun fetch(tries: List<Try>) {
        val end = System.currentTimeMillis() + FETCH_MS
        val all = tries.map { t -> t to crew.submit<Bitmap?> { runCatching { app.pictures.get(t.pic, Pictures.WIDE) }.getOrNull() } }
        for ((t, f) in all) t.image = runCatching { f.get((end - System.currentTimeMillis()).coerceAtLeast(1), TimeUnit.MILLISECONDS) }.getOrNull()
    }

    /** One look at [some] of them together. Without an answer they stay as they are, unpointed. */
    private fun look(some: List<Try>, wants: List<Lesson.Want>) {
        val board = Pictures.board(some.map { it.image!! })
        val asks = some.mapIndexed { k, t -> wants[t.i].let { Aim.Ask(k + 1, it.words, it.scene, it.spots) } }
        val seen = runCatching { app.brain().aim(board.sheet, asks, board.cells) }.getOrNull() ?: return
        some.forEachIndexed { k, t -> t.seen = seen[k + 1] }
    }

    private suspend fun words(b: Bitmap): List<UiElement> = runCatching { reader(b) }.getOrDefault(emptyList())

    companion object {
        /** Pictures tried for one step. */
        private const val CHOICE = 2
        /** Drawings asked for in one go; more take turns side by side. */
        private const val AT_ONCE = 4
        private const val SEARCH_MS = 4_000L
        private const val FETCH_MS = 6_000L
        private val eyes by lazy { OnDeviceEyes() }
        /** Reads what is written on a picture. */
        internal var reader: suspend (Bitmap) -> List<UiElement> = { eyes.read(it, 1) }
    }
}

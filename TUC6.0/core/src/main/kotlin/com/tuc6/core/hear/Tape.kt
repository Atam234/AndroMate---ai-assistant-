package com.tuc6.core.hear

/**
 * One spoken order being recorded, 16 kHz mono. Whoever holds the microphone feeds it ([add], from
 * its own thread) and it ends by itself when the order has been said. [head]: the last moment of
 * sound before the recording began, so "Jarvis, buksan ang YouTube" in one breath loses nothing.
 */
class Tape(floor: NoiseFloor = NoiseFloor(), head: ShortArray = ShortArray(0)) {
    private val ends = Endpointer(floor, headMs = head.size * 1000 / Endpointer.RATE)
    private var pcm = ShortArray(maxOf(head.size, Endpointer.RATE * 3))
    private var size = 0
    private var fed = 0
    private var told: ((ShortArray?) -> Unit)? = null
    private var order: ShortArray? = null

    @Volatile var over = false; private set
    /** How loud the voice is now, 0..1. */
    @Volatile var level = 0f; private set
    val speaking: Boolean @Synchronized get() = ends.state == Endpointer.State.SPEAKING

    /** Called after each piece of sound, on the microphone's thread, until [close]. */
    @Volatile var onMore: (() -> Unit)? = null
    /** See [Endpointer.patienceMs]. */
    var patienceMs: Int? by ends::patienceMs
    /** The quiet it waited for after the last word, in milliseconds. */
    val quietMs: Int @Synchronized get() = ends.quiet
    /** Where the order begins, once someone speaks. */
    val from: Int @Synchronized get() = ends.from
    /** Everything recorded from sample [at] on. */
    @Synchronized fun since(at: Int): ShortArray = if (at >= size) ShortArray(0) else pcm.copyOfRange(at, size)

    init { if (head.isNotEmpty()) add(head, head.size) }

    /** Takes [n] more samples; false when it needs no more (the order was said, nothing was, or [close]). */
    fun add(sound: ShortArray, n: Int): Boolean {
        val done: ((ShortArray?) -> Unit)?
        var more = false
        synchronized(this) {
            if (over) return false
            if (size + n > pcm.size) pcm = pcm.copyOf(maxOf(pcm.size * 2, size + n))
            sound.copyInto(pcm, size, 0, n); size += n
            fed = ends.add(pcm, fed, size)
            level = ((NoiseFloor.loudness(sound, 0, n) + 55f) / 40f).coerceIn(0f, 1f)
            when (ends.state) {
                Endpointer.State.DONE -> order = ends.span(size).let { pcm.copyOfRange(it.first, it.last + 1) }
                Endpointer.State.NOTHING -> Unit
                else -> { more = true }
            }
            over = !more
            done = if (more) null else told
        }
        onMore?.invoke()
        if (more) return true
        done?.invoke(order)
        return false
    }

    /** TUC's own chime sounds now: it is not a voice. */
    @Synchronized fun ignore(ms: Int) = ends.ignore(ms)

    /** [f] gets the order, or null when nothing was said; at once if it is over already. */
    fun whenOver(f: (ShortArray?) -> Unit) {
        synchronized(this) { if (!over) { told = f; return } }
        f(order)
    }

    /** The microphone was lost: ends with what there is, which is nothing. */
    fun cut() {
        val done = synchronized(this) { if (over) return; over = true; told }
        done?.invoke(null)
    }

    /** Nobody wants it any more. */
    @Synchronized fun close() { over = true; told = null; onMore = null }
}

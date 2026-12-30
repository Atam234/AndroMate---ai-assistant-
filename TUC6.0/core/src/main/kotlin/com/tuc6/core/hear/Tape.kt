package com.tuc6.core.hear

/**
 * One spoken order being recorded, 16 kHz mono. Whoever holds the microphone feeds it ([add], from
 * its own thread) and it ends by itself when the order has been said. [head]: the last moment of
 * sound before the recording began, so "Jarvis, buksan ang YouTube" in one breath loses nothing.
 * [whispered]: the name before it was whispered.
 */
class Tape(floor: NoiseFloor = NoiseFloor(), head: ShortArray = ShortArray(0), whispered: Boolean = false) {
    private val ends = Endpointer(floor, headMs = head.size * 1000 / Endpointer.RATE)
    private var pcm = ShortArray(maxOf(head.size, Endpointer.RATE * 3))
    private var size = 0
    private var fed = 0
    private var told: ((ShortArray?) -> Unit)? = null
    private var order: ShortArray? = null

    @Volatile var over = false; private set
    /** The order is being whispered ([Whisper]). Known soon after it begins. */
    @Volatile var whisper = whispered; private set
    private val band = SpeechBand()
    private var judged = 0
    /** How far the voice rises above the room now, 0..1. */
    @Volatile var level = 0f; private set
    val speaking: Boolean @Synchronized get() = ends.state == Endpointer.State.SPEAKING

    /** Called after each piece of sound, on the microphone's thread, until [close]. */
    @Volatile var onMore: (() -> Unit)? = null
    /** See [Endpointer.patienceMs]. */
    var patienceMs: Int? by ends::patienceMs
    /** The quiet it waited for after the last word, in milliseconds. */
    val quietMs: Int @Synchronized get() = ends.quiet
    /** How loud the room is, in dB above 500 Hz. */
    val roomDb: Float @Synchronized get() = ends.room
    /** See [Endpointer.unsure]. */
    val unsure: Boolean @Synchronized get() = ends.unsure
    /** Where the order begins, once someone speaks. */
    val from: Int @Synchronized get() = ends.from
    /** Where the last word so far ends. */
    val saidTo: Int @Synchronized get() = (fed - ends.quiet * Endpointer.RATE / 1000).coerceAtLeast(0)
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
            level = ((band.loudness(sound, 0, n) - maxOf(ends.room, QUIET_ROOM_DB)) / 30f).coerceIn(0f, 1f)
            judge()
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

    /** Whisper or voice? Looked at again every quarter of a second, and once more at the end. */
    private fun judge() {
        val state = ends.state
        if (state != Endpointer.State.SPEAKING && state != Endpointer.State.DONE) return
        val said = ends.span(size)
        val length = said.last + 1 - said.first
        if (length < ENOUGH || (state == Endpointer.State.SPEAKING && size - judged < Endpointer.RATE / 4)) return
        judged = size
        whisper = Whisper.isIn(pcm, maxOf(said.first, said.last + 1 - LOOK_BACK), said.last + 1)
    }

    /** See [Endpointer.enough]. The tape ends with the next piece of sound. */
    @Synchronized fun enough() = ends.enough()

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

    private companion object {
        const val QUIET_ROOM_DB = -85f
        const val ENOUGH = Endpointer.RATE * 4 / 10
        const val LOOK_BACK = Endpointer.RATE * 3
    }
}

package com.tuc6.core.agent

/**
 * A reply that is still being written while the order it answers is known already. Whoever wrote it
 * down tells [more] and [end]; whoever shows it [follow]s along, from any moment on.
 */
class Coming {
    private var soFar = ""
    private var over: Result<Mind.Reply?>? = null
    private val lock = Object()

    fun more(text: String) = synchronized(lock) { soFar = text; lock.notifyAll() }
    fun end(r: Result<Mind.Reply?>) = synchronized(lock) { if (over == null) over = r; lock.notifyAll() }

    /** Waits for the whole reply; [onText] gets the words so far each time there are more. Not on the main thread. */
    fun follow(onText: (String) -> Unit): Mind.Reply? {
        var shown = ""
        while (true) {
            val (text, end) = synchronized(lock) {
                while (over == null && soFar == shown) lock.wait()
                soFar to over
            }
            if (text != shown) { shown = text; onText(text) }
            if (end != null) return end.getOrThrow()
        }
    }
}

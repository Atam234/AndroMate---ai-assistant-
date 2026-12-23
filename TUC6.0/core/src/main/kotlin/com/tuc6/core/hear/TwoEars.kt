package com.tuc6.core.hear

/**
 * Two listeners heard the same order: Gemini's live line writes it down in the cloud, and the
 * recognizer on the phone ([OnPhone]) writes it down here. What one of them wrote may be wrong; when
 * both wrote the same sounds, it is not. So a whisper need not be sent off and thought about a second
 * time, which is what took so long, and an order the phone knows is done by whoever has it first.
 */
object TwoEars {
    enum class Ear { LINE, PHONE }

    sealed class Verdict {
        /** Act on [said]. */
        data class Go(val said: String, val by: Ear, /** Both heard it. */ val both: Boolean = false) : Verdict()
        /** One of them is not ready, and is worth waiting for. */
        data object Wait : Verdict()
        /** Neither can be trusted: the AI has to hear the sound itself. [guess]: what they made of it. */
        data class Listen(val guess: String) : Verdict()
    }

    /**
     * [line], [phone]: what each wrote, without the wake name; null: still busy; "": nothing, or it is
     * not there. [clear]: the phone knows by itself what to do with these words. [sound]: the words make sense.
     */
    fun judge(line: String?, phone: String?, how: Sound.How, clear: (String) -> Boolean, sound: (String) -> Boolean): Verdict {
        val l = line?.trim(); val p = phone?.trim()
        fun good(t: String?) = !t.isNullOrBlank() && !Hearing.isReply(t) && sound(t)
        if (good(l) && (how == Sound.How.VOICE || clear(l!!))) return Verdict.Go(l!!, Ear.LINE, both = p != null && alike(l, p, how))
        // The phone's own words are rougher: alone, they count only for an order it knows.
        if (l.isNullOrBlank() && good(p) && clear(p!!)) return Verdict.Go(p, Ear.PHONE)
        if (l == null || p == null) return Verdict.Wait
        if (good(l) && alike(l, p, how)) return Verdict.Go(l, Ear.LINE, both = true)
        if (l.isNotBlank() && good(p) && clear(p!!)) return Verdict.Go(p, Ear.PHONE)
        return Verdict.Listen(listOf(l, p).filter { it.isNotBlank() && !Hearing.isReply(it) }.distinct().joinToString("\" or \""))
    }

    /** The same sounds, however they were spelled. */
    fun alike(a: String, b: String, how: Sound.How): Boolean = a.isNotBlank() && b.isNotBlank() && Sound.likeness(a, b, how) >= SAME

    private const val SAME = 0.75f
}

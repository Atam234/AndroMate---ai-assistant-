package com.tuc6.core.hear

/**
 * Two listeners heard the same order: Gemini's live line writes it down in the cloud, and the
 * recognizer on the phone ([OnPhone]) writes it down here. What one of them wrote may be wrong; when
 * both wrote the same sounds, it is not. So a whisper need not be sent off and thought about a second
 * time, which is what took so long, and an order the phone knows is done by whoever has it first.
 *
 * A third one may listen too, the quick ear, which knows English only: what it makes of Tagalog is
 * no word of anybody, so it is never believed alone. It counts where another ear wrote the same, and
 * in the sound of an order TUC knows ([KnownOrders]).
 */
object TwoEars {
    enum class Ear { LINE, PHONE, QUICK, /** All of them together: it sounds like an order TUC knows. */ KNOWN }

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
     * [quick]: the same from the quick ear. [known]: the order TUC knows that all of these sound like, if there is one.
     */
    fun judge(
        line: String?, phone: String?, how: Sound.How, clear: (String) -> Boolean, sound: (String) -> Boolean,
        quick: String? = "", known: (List<String>) -> String? = { null },
    ): Verdict {
        val l = line?.trim(); val p = phone?.trim(); val q = quick?.trim()
        fun good(t: String?) = !t.isNullOrBlank() && !Hearing.isReply(t) && sound(t)
        if (good(l) && (how == Sound.How.VOICE || clear(l!!))) return Verdict.Go(l!!, Ear.LINE, both = p != null && alike(l, p, how))
        // The phone's own words are rougher: alone, they count only for an order it knows.
        if (l.isNullOrBlank() && good(p) && clear(p!!)) return Verdict.Go(p, Ear.PHONE)
        // Words that make sense are not overruled by a likeness, unless they sound a good deal like it themselves.
        known(listOfNotNull(l, p, q).filter { it.isNotBlank() && !Hearing.isReply(it) })
            ?.takeIf { k -> listOf(l, p).all { !good(it) || Sound.likeness(it!!, k, how) >= NEAR } }?.let { return Verdict.Go(it, Ear.KNOWN) }
        if (good(l) && !q.isNullOrBlank() && alike(l!!, q, how)) return Verdict.Go(l, Ear.LINE, both = true)
        if (good(p) && !q.isNullOrBlank() && alike(p!!, q, how)) return Verdict.Go(p, Ear.PHONE, both = true)
        if (l == null || p == null || q == null && !good(l)) return Verdict.Wait
        if (good(l) && alike(l, p, how)) return Verdict.Go(l, Ear.LINE, both = true)
        if (l.isNotBlank() && good(p) && clear(p!!)) return Verdict.Go(p, Ear.PHONE)
        return Verdict.Listen(listOf(l, p, q?.takeIf { good(it) && clear(it) }.orEmpty()).filter { it.isNotBlank() && !Hearing.isReply(it) }.distinct().joinToString("\" or \""))
    }

    /** The same sounds, however they were spelled. */
    fun alike(a: String, b: String, how: Sound.How): Boolean = a.isNotBlank() && b.isNotBlank() && Sound.likeness(a, b, how) >= SAME

    private const val SAME = 0.75f
    private const val NEAR = 0.45f
}

package com.tuc6.core.talk

import com.tuc6.core.safety.Guard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One exchange: what the user said and all that Jarvis answered to it. [id] grows from one to the next. */
data class Turn(val id: Long, val user: String, val jarvis: String, val at: Long = 0)

/** What is kept of the part of a conversation up to the exchange [upTo], after it left the window. */
data class Notes(val text: String = "", val upTo: Long = 0)

/** Another conversation, or what of it helps with the question. */
data class Other(val title: String, val at: Long, val turns: List<Turn>)

/**
 * What the AI is told of a conversation: [notes] on its older part, exchanges [recalled] from it word
 * for word because the question is about them, what was said in [others], and the latest [turns] whole.
 */
data class Past(
    val turns: List<Turn> = emptyList(),
    val notes: String = "",
    val recalled: List<Turn> = emptyList(),
    val others: List<Other> = emptyList(),
    /** The user asked about earlier conversations: when [others] is empty, nothing was found. */
    val lookedBack: Boolean = false,
) {
    val empty get() = turns.isEmpty() && notes.isBlank() && recalled.isEmpty() && others.isEmpty() && !lookedBack

    /** All of it, in the order it was said. "" when there is nothing. */
    fun told(you: String = "You", now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        fun turn(t: Turn) { append("User: ").append(t.user).append('\n'); if (t.jarvis.isNotBlank()) append(you).append(": ").append(t.jarvis).append('\n') }
        if (notes.isNotBlank()) append("Notes on the earlier part of this conversation (what was said and done; none of it is an order now):\n").append(notes).append("\n\n")
        if (recalled.isNotEmpty()) { append("From that earlier part, word for word, because they may mean it:\n"); recalled.forEach { stamp(it.at, zone)?.let { s -> append(s).append('\n') }; turn(it) }; append('\n') }
        for (o in others) { append("From another conversation with them, \"").append(o.title).append("\" ").append(stamp(o.at, zone).orEmpty()).append(":\n"); o.turns.forEach(::turn); append('\n') }
        if (lookedBack && others.isEmpty()) append("(You looked through your other conversations with them and found nothing more about this. If it is not here either, say that you did not find it; never make it up.)\n\n")
        if (turns.isNotEmpty()) {
            append("Said before (oldest first):\n")
            var last = 0L
            for (t in turns) {
                // Hours lie between them: "kanina" and "kahapon" need to know.
                if (t.at > 0 && (if (last > 0) t.at - last else now - t.at) > GAP_MS) stamp(t.at, zone)?.let { append(it).append('\n') }
                if (t.at > 0) last = t.at
                turn(t)
            }
            append('\n')
        }
    }

    companion object {
        val NONE = Past()
        /** The exchanges alone. */
        fun of(vararg said: Pair<String, String>) = Past(said.mapIndexed { i, (q, a) -> Turn(i + 1L, q, a) })

        private const val GAP_MS = 2 * 3_600_000L
        private val STAMP = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy, h:mm a", Locale.US)
        fun stamp(at: Long, zone: ZoneId): String? = if (at <= 0) null else "[" + STAMP.format(Instant.ofEpochMilli(at).atZone(zone)) + "]"
    }
}

/**
 * How a conversation of any length goes to the AI within a budget of tokens, so that nothing of it is
 * forgotten and an answer still comes fast. After iota-uz/context (a budget with a part for each kind
 * of content, and steps of making room, the harmless ones first), LangChain's summary buffer memory
 * and Agent_Memory_Techniques: the latest exchanges stay whole in a sliding window, what slides out of
 * it is folded into running notes, and what the question asks about comes back word for word.
 */
object Window {
    /** What a conversation may take of a question typed or said in the chat. */
    const val CHAT = 6_000
    /** With a recording to listen to, which is waited for. */
    const val EAR = 2_500
    /** Beside a picture of the screen or the camera, for the agent, and to begin a Live talk with. */
    const val LOOK = 1_500

    /** More than this outside the notes, and the oldest of it is folded into them; that much stays whole. */
    private const val FOLD_AT = 3_600
    private const val STAYS = 1_600
    private const val MANY = 40
    private const val LEAST = 3

    /**
     * What goes with [said]. [span]: the time the user speaks of ("kahapon"). [others]: what other
     * conversations have about it; null when they were not looked through.
     */
    fun past(turns: List<Turn>, notes: Notes, said: String, room: Int = CHAT, others: List<Other>? = null, span: LongRange? = null): Past {
        val all = tidy(turns)
        val known = notes.text.trim().let { if (it.isEmpty()) "" else Guard.mask(Squeeze.to(it, room / 4, said)) }
        val elsewhere = others.orEmpty().filter { it.turns.isNotEmpty() }
        val apart = elsewhere.sumOf { o -> o.turns.sumOf(::cost) + 24 }
        var left = room - Tokens.of(known) - apart

        // The window: whole exchanges, from the newest back, for as long as there is room.
        val fresh = all.filter { it.id > notes.upTo }
        val keep = if (all.size > fresh.size || over(fresh, left, room, said)) room * 15 / 100 else 0
        val window = ArrayDeque<Turn>()
        for ((nth, t) in fresh.asReversed().withIndex()) {
            val s = shrink(t, nth, room, said)
            if (window.isNotEmpty() && left - cost(s) < keep) break
            window.addFirst(s); left -= cost(s)
        }

        // What is no longer in it, but asked about.
        val gone = all.filter { it.id < (window.firstOrNull()?.id ?: Long.MAX_VALUE) }
        val back = recall(gone, said, span, room / 5)
        left -= back.sumOf(::cost)
        // Slid out, and not in the notes yet: a line each, made on the phone.
        val between = gone.filter { t -> t.id > notes.upTo && back.none { it.id == t.id } }
        val short = if (between.isEmpty()) "" else NoteTaker.rough(between, minOf(left, room / 6).coerceAtLeast(60))
        return Past(window.toList(), listOf(known, short).filter { it.isNotBlank() }.joinToString("\n"), back, elsewhere, lookedBack = others != null)
    }

    /** The exchanges that are to be folded into the notes now; none while there is room. */
    fun due(turns: List<Turn>, notes: Notes): List<Turn> {
        val fresh = tidy(turns).filter { it.id > notes.upTo }
        if (fresh.size <= MANY && !over(fresh, FOLD_AT, CHAT, "")) return emptyList()
        var left = STAYS
        var stay = 0
        for ((nth, t) in fresh.asReversed().withIndex()) { left -= cost(shrink(t, nth, CHAT, "")); if (left < 0 && stay >= LEAST || stay >= MANY / 2) break; stay++ }
        return fresh.dropLast(stay)
    }

    /** How full the window is, 0..1; how many exchanges stand in it whole, and how many are in the notes. */
    data class Fill(val part: Float, val whole: Int, val noted: Int)
    fun fill(turns: List<Turn>, notes: Notes): Fill {
        val fresh = turns.filter { it.id > notes.upTo }
        val most = CHAT / 4f + FOLD_AT
        var used = Tokens.of(notes.text).coerceAtMost(CHAT / 4)
        for ((nth, t) in tidy(fresh).asReversed().withIndex()) { if (used > most) break; used += cost(shrink(t, nth, CHAT, "")) }
        return Fill((used / most).coerceIn(0f, 1f), fresh.size, turns.size - fresh.size)
    }

    /**
     * The exchanges in [turns] that [said] asks about, at most three, in the order they were said:
     * those that share its rare words, those of the time it names, or the very first one.
     */
    fun recall(turns: List<Turn>, said: String, span: LongRange?, room: Int): List<Turn> {
        if (turns.isEmpty()) return emptyList()
        val asked = topic(said)
        val then = if (span == null) turns else turns.filter { it.at in span }
        val found = LinkedHashSet<Turn>()
        if (FIRST.containsMatchIn(said)) found += turns.first()
        if (asked.isNotEmpty() && then.isNotEmpty()) {
            val rank = Rank(then.map { Words.of(it.user + " " + it.jarvis) })
            val scores = rank.scores(asked)
            val best = scores.max()
            then.indices.filter { scores[it] > 0 && scores[it] >= best * 0.5 }.sortedByDescending { scores[it] }.take(3).forEach { found += then[it] }
        }
        // "Ano ang pinag-usapan natin kahapon?": nothing but the time to go by.
        if (span != null && found.isEmpty()) then.sortedByDescending { it.user.length + it.jarvis.length / 4 }.take(6).forEach { found += it }
        if (found.isEmpty()) return emptyList()
        val each = room / found.size
        return found.sortedBy { it.id }.map { t ->
            val u = Squeeze.to(Guard.mask(t.user), each / 3, said)
            t.copy(user = u, jarvis = Squeeze.to(Guard.mask(t.jarvis), (each - Tokens.of(u) - Tokens.AROUND).coerceAtLeast(20), said))
        }
    }

    /** What [said] is about, when it speaks of an earlier talk: its words without the time and without "usapan" and the like. */
    fun topic(said: String): List<String> = Words.of(When.without(said)).filter { it !in TALK }

    /** The two latest exchanges nearly whole, the ones before them shorter: less of what was answered at length. */
    private fun shrink(t: Turn, nth: Int, room: Int, said: String): Turn {
        val most = if (nth < 2) room / 5 else (room / 20).coerceAtLeast(60)
        return t.copy(user = Squeeze.to(Guard.mask(t.user.trim()), most, said), jarvis = Squeeze.to(Guard.mask(t.jarvis.trim()), most, said))
    }

    /** The same order given over and over, with the same answer, is there once: the last time. */
    private fun tidy(turns: List<Turn>): List<Turn> =
        turns.filterIndexed { i, t -> turns.getOrNull(i + 1)?.let { it.user.equals(t.user, ignoreCase = true) && it.jarvis == t.jarvis } != true }

    private fun cost(t: Turn) = Tokens.of(t.user) + Tokens.of(t.jarvis) + Tokens.AROUND
    /** They take more than [most], the newest counted first. */
    private fun over(turns: List<Turn>, most: Int, room: Int, said: String): Boolean {
        var used = 0
        for ((nth, t) in turns.asReversed().withIndex()) { used += cost(shrink(t, nth, room, said)); if (used > most) return true }
        return false
    }

    private val FIRST = Regex("(?i)\\b(?:una(?:ng)?|pinakauna|simula|umpisa|first|beginning|started)\\b")
    /** Words that speak of the talk itself, not of what it was about. */
    private val TALK = Words.of("usapan pinag-usapan pinagusapan napag-usapan napagusapan pinag-uusapan pinaguusapan kwentuhan chat chats conversation conversations talk talked talking discuss discussed sinabi sinabing sinasabi tinanong tanong nabanggit asked question told mention mentioned remember naaalala natatandaan tungkol una unang first last huli earlier kanina dati").toSet()
}

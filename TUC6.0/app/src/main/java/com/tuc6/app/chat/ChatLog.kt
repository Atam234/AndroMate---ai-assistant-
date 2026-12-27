package com.tuc6.app.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import com.tuc6.app.tuc
import com.tuc6.core.talk.Across
import com.tuc6.core.talk.Notes
import com.tuc6.core.talk.Past
import com.tuc6.core.talk.TalkIntent
import com.tuc6.core.talk.When
import com.tuc6.core.talk.Window
import com.tuc6.core.web.Extras
import com.tuc6.core.web.Rich
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The conversation with Jarvis that is open now, whoever adds to it: the chat screen in the app, the
 * wake word in any other app, the camera, the agent's progress. It is one of many, all kept on the
 * phone ([Chats]). Every change is told to the listeners on the main thread.
 */
class ChatLog(private val ctx: Context) {
    enum class Who { USER, TUC, SYSTEM }
    enum class State { IDLE, LISTENING, THINKING, ACTING, LIVE }

    /** [home]: the conversation it stands in, open or not. An answer still on its way goes there. */
    inner class Msg internal constructor(internal val home: Chat, val id: Long, val who: Who, text: String, val time: Long, kept: Boolean = false) {
        private var settled = false
        /** TUC's own sentences appear in the language you speak ([TucApp.phrase]); the AI's already are. */
        var text: String = if (who == Who.TUC && !kept) ctx.tuc.phrase(text) else text
            set(v) { field = if (who == Who.TUC) ctx.tuc.phrase(v) else v; changed(this) }
        /** A page with more about it, opened by a button under the message. */
        var link: String = ""
            set(v) { field = v; changed(this) }
        /** Pictures, sources, and where the thing explained is done. */
        var extras: Extras = Extras()
            set(v) { field = v; changed(this) }
        /** What was remembered with it, shown under it; "" only opens the memory. */
        var memory: String? = null
            set(v) { field = v; changed(this) }
        /** Asked of the camera, about what stood before it. */
        var camera = false
            set(v) { field = v; changed(this) }
        /** What it says, without the signs for pictures and sources. */
        val plain: String get() = if (who == Who.TUC) Rich.plain(text) else text
        /** What of it the AI is told later on: no hints for the eye, and what the phone did marked as done, so that it is not taken for a way to answer. */
        internal val told: String get() = saying?.takeIf { it.first === text && it.second == (replay != null) }?.third ?: when {
            text.startsWith("⟳") -> ""
            who == Who.USER -> (if (camera) "(asked of the camera) " else "") + text
            else -> {
                val t = NOT_SAID.replace(plain, "").trim()
                val from = extras.sources.map { it.host }.filter { it.isNotBlank() }.distinct()
                when {
                    t.startsWith("⚡ ") || t.startsWith("✓ ") -> "[done on the phone: ${t.drop(2)}]"
                    replay != null || "\n↗ " in text -> "[pointed at it on the screen] $t"
                    from.isNotEmpty() -> "$t\n[from ${from.take(5).joinToString(", ")}${if (from.size > 5) " and ${from.size - 5} more" else ""}${if (extras.pics.isNotEmpty()) "; with ${extras.pics.size} pictures" else ""}]"
                    else -> t
                }
            }
        }.also { saying = Triple(text, replay != null, it) }
        private var saying: Triple<String, Boolean, String>? = null
        /** Tapping the message points at its marks again (an index into the service's answers). */
        var replay: Int? = null
            internal set
        /** A yes/no question: the screen shows OO / HINDI under it until answered. */
        var question: ((Boolean) -> Unit)? = null
            internal set
        var answered: Boolean? = null
            internal set
        /** Which of these is meant: a button for each until one is picked. */
        var choices: List<String> = emptyList()
            internal set
        internal var pick: ((String?) -> Unit)? = null
        /** The one that was picked, "" for none of them. */
        var picked: String? = null
            internal set
        fun append(s: String) { text += s }
        /** Show it anew (its buttons changed). */
        fun touch() = changed(this)
        /** From now on what changes in it is shown and kept. */
        internal fun settle() = apply { settled = true }
        internal val ready get() = settled
    }

    interface Listener {
        /** [m] changed or was added; null: everything changed (another conversation is open). */
        fun onChat(m: Msg?)
        /** Only [state], [status], [live], [heard] or [level] changed. */
        fun onState()
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())
    private val store = Chats(ctx)
    private val keeper by lazy { NoteKeeper(ctx.tuc) { c -> keep(c) } }
    private var lastId = 0L
    /** Grows from one message to the next, in whichever conversation. */
    private fun nextId(): Long { lastId = maxOf(lastId + 1, System.currentTimeMillis()); return lastId }

    /** The conversation that is open. */
    @Volatile var chat: Chat
        private set
    /** Conversations that were open a moment ago: what still goes on in them goes on. */
    private val lately = LinkedHashMap<Long, Chat>()

    val messages: List<Msg> get() = chat.messages

    var state = State.IDLE
        set(v) {
            if (field == v) return
            // "LISTENING" must not stay up when nobody listens any more.
            if (field == State.LISTENING && "LISTENING" in status) status = ""
            field = v; heard = ""; level = 0f; whisper = false; tellState()
        }
    /** The words heard so far, while listening. */
    var heard = ""
        set(v) { if (field != v) { field = v; tellState() } }
    /** How loud the voice is, 0..1, while listening. */
    var level = 0f
        set(v) { if (field != v) { field = v; tellState() } }
    /** What is being said is whispered. */
    var whisper = false
        set(v) { if (field != v) { field = v; tellState() } }
    var status = ""
        private set
    var live = false
        private set

    init {
        chat = store.start(::read, ::write) ?: Chat(nextId())
        lately[chat.id] = chat
        if (!chat.empty) keeper.measure(chat)
    }

    fun listen(l: Listener) { listeners += l }
    fun unlisten(l: Listener) { listeners -= l }

    fun add(who: Who, text: String): Msg {
        val m = Msg(chat, nextId(), who, text, System.currentTimeMillis()).settle()
        synchronized(chat.list) { chat.list += m; while (chat.list.size > MAX) chat.list.removeAt(0) }
        tell(m)
        return m
    }

    fun has(m: Msg) = synchronized(m.home.list) { m in m.home.list }

    /** Takes [m] out again (it turned out that there was nothing to say). */
    fun remove(m: Msg) { synchronized(m.home.list) { m.home.list.remove(m) }; if (m.home === chat) tell(null) else keep(m.home) }

    fun setReplay(m: Msg, index: Int) { m.replay = index; changed(m) }

    /** A question with yes/no buttons; [onAnswer] runs once, on the main thread. */
    fun ask(text: String, onAnswer: (Boolean) -> Unit): Msg = add(Who.TUC, text).also { it.question = onAnswer; changed(it) }

    fun answer(m: Msg, yes: Boolean) {
        val cb = m.question ?: return
        m.question = null; m.answered = yes
        changed(m)
        cb(yes)
    }

    /** Asks which of [options] is meant; [onPick] runs once, on the main thread, with null for none of them. */
    fun choose(text: String, options: List<String>, onPick: (String?) -> Unit): Msg = add(Who.TUC, text).also { it.choices = options; it.pick = onPick; changed(it) }

    /** The question of [choose] that still waits: only while it is the last thing that was said. */
    val choice: Msg? get() = messages.lastOrNull { it.who != Who.SYSTEM }?.takeIf { it.pick != null }

    fun pick(m: Msg, option: String?) {
        val cb = m.pick ?: return
        m.pick = null; m.picked = option.orEmpty()
        changed(m)
        cb(option)
    }

    fun setStatus(s: String) { status = s; tellState() }
    fun setLive(on: Boolean) { live = on; tellState() }

    // ---- one of many ------------------------------------------------------------------------------------

    /** All conversations that are kept, the latest first. */
    val chats: List<Chats.Entry> get() = store.entries

    /**
     * A new conversation; the one before stays in the history. [notes]: what it knows from the start,
     * of the conversation called [from].
     */
    fun fresh(notes: String = "", from: String = "") {
        if (chat.empty && notes.isBlank()) return
        flush()
        show(Chat(nextId()).also { it.notes = Notes(notes, 0) })
        if (from.isNotBlank()) add(Who.SYSTEM, "GOES ON FROM ▸ $from")
    }

    /** Opens the conversation [id] again; false when it is gone. */
    fun open(id: Long): Boolean {
        if (id == chat.id) return true
        val c = lately[id] ?: store.load(id, ::read) ?: return false
        flush()
        show(c)
        return true
    }

    private fun show(c: Chat) {
        chat = c
        lately.remove(c.id); lately[c.id] = c
        // Those whose answer is still being written, or whose question waits, are not let go.
        lately.values.filter { o -> o !== c && o.messages.none { it.text.startsWith("⟳") || it.question != null } }.dropLast(3).forEach { lately.remove(it.id) }
        store.open(c.id)
        keeper.measure(c)
        listeners.forEach { it.onChat(null); it.onState() }
    }

    fun delete(id: Long) = forget(setOf(id))
    fun deleteAll() = forget(store.entries.map { it.id }.toSet() + chat.id)
    /** Deletes the conversation that is open. */
    fun clear() = forget(setOf(chat.id))

    private fun forget(ids: Set<Long>) {
        for (i in ids) lately.remove(i)?.let { c -> synchronized(dirty) { dirty -= c }; synchronized(c.list) { c.list.clear() } }
        store.delete(ids)
        if (chat.id in ids) show(Chat(nextId()))
    }

    /** What was said in the others ([Across]); not on the main thread. */
    fun others(span: LongRange? = null, except: Long = chat.id): List<Across.Talk> = store.talks(span, except, ::read)

    /** The conversation up to now. Taken on the main thread, before what is asked now is added. */
    fun soFar() = SoFar(chat, messages, chat.notes)

    inner class SoFar internal constructor(private val chat: Chat, private val said: List<Msg>, private val notes: Notes) {
        /**
         * What of it goes to the AI with [asked], in at most [room] tokens. When they ask what was said
         * before ("ano ang pinag-usapan natin kahapon?"), the other conversations are looked through as
         * well, on the phone. Not on the main thread.
         */
        fun past(asked: String, room: Int = Window.CHAT): Past {
            val back = TalkIntent.asksBack(asked)
            val span = if (back) When.of(asked, System.currentTimeMillis()) else null
            val others = if (back) Across.about(others(span, chat.id), asked, span, room / 4) else null
            return Window.past(Chat.turns(said), notes, asked, room, others, span)
        }
    }

    // ---- where it is shown ---------------------------------------------------------------------------

    /** The chat screen, or the chat head's panel over another app. */
    interface Place {
        /** It lies over the app in front: what is asked there is about that app. */
        val floating: Boolean
        /** Out of the way, so that TUC can see and touch the app behind. */
        fun stepAside()
    }

    @Volatile private var visible = false
    private var place: WeakReference<Place>? = null
    /** When the chat last stepped aside for the app behind it (to look at it or act on it), and how long that takes. */
    @Volatile var leftAt = 0L
        private set
    @Volatile var leavesIn = 0L
        private set
    /** Text to put in the input box (an example, a follow-up). */
    var draft: String? = null
    /** Listen as soon as the chat screen is there (the chat head was held, and only a screen of the app may use the microphone now). */
    var talkFirst = false

    fun attach(p: Place) { place = WeakReference(p); visible = true }
    fun detach(p: Place) { if (place?.get() === p) visible = false }

    /** The chat is in front, as a screen of its own or as a panel over another app. */
    val isOpen: Boolean get() = visible
    /** The chat screen itself is in front: there is no other app to speak about. */
    val inApp: Boolean get() = visible && place?.get()?.floating == false

    /** Steps aside so TUC can see and point at the app behind. */
    fun close(): Boolean {
        val p = place?.get() ?: return false
        if (!visible) return false
        leftAt = SystemClock.uptimeMillis()
        leavesIn = if (p.floating) PANEL_MS else SCREEN_MS
        visible = false
        main.post { p.stepAside() }
        return true
    }

    /** Brings the chat up from anywhere: over the app in front when the chat head is on, else as the chat screen. True for the first. */
    fun open(): Boolean {
        if (ctx.tuc.head.expand()) return true
        runCatching { ctx.startActivity(ChatActivity.intent(ctx)) }
        return false
    }

    // ---- on the phone ------------------------------------------------------------------------------

    private val dirty = LinkedHashSet<Chat>()
    private val saver = Runnable { flush(); keeper.look(chat) }

    private fun tell(m: Msg?) {
        if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it.onChat(m) } else main.post { listeners.forEach { it.onChat(m) } }
        keep(chat)
    }

    private fun tellState() {
        if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it.onState() } else main.post { listeners.forEach { it.onState() } }
    }

    private fun changed(m: Msg) { if (!m.ready) return; if (m.home === chat) tell(m) else keep(m.home) }

    /** To be written down, a moment after the last change. */
    private fun keep(c: Chat) {
        synchronized(dirty) { dirty += c }
        main.removeCallbacks(saver); main.postDelayed(saver, 1500)
    }

    /** Writes down now what is not yet. */
    fun flush() {
        main.removeCallbacks(saver)
        val all = synchronized(dirty) { dirty.toList().also { dirty.clear() } }
        for (c in all) store.save(c, ::write)
    }

    /** The notes of [c] were written anew. */
    internal fun renew(c: Chat) { keep(c); keeper.measure(c) }

    /** The window of [c] is fuller, or emptier, than before. */
    internal fun refill(c: Chat) { if (c === chat) tellState() }

    /** For tests: all of it is on the phone. */
    internal fun settle() { flush(); store.settle() }

    private fun write(c: Chat): JSONObject {
        val arr = JSONArray()
        for (m in c.messages) if (!m.text.startsWith("⟳")) arr.put(JSONObject().put("i", m.id).put("w", m.who.name).put("t", m.text).put("at", m.time).put("l", m.link).apply { m.memory?.let { put("m", it) }; if (m.camera) put("c", true); if (!m.extras.empty) put("x", m.extras.encode()) })
        return JSONObject().put("title", c.title).put("notes", c.notes.text).put("upTo", c.notes.upTo).put("msgs", arr)
    }

    private fun read(id: Long, o: JSONObject): Chat {
        val c = Chat(id)
        c.title = o.optString("title"); c.notes = Notes(o.optString("notes"), o.optLong("upTo"))
        val arr = o.getJSONArray("msgs")
        var last = 0L
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            // An older TUC did not number them.
            last = maxOf(last + 1, m.optLong("i", m.optLong("at")))
            c.list += Msg(c, last, runCatching { Who.valueOf(m.getString("w")) }.getOrDefault(Who.SYSTEM), m.getString("t"), m.optLong("at"), kept = true).also {
                it.link = m.optString("l"); if (m.has("m")) it.memory = m.getString("m"); it.camera = m.optBoolean("c"); if (m.has("x")) it.extras = Extras.decode(m.getString("x")).settled()
            }.settle()
        }
        return c
    }

    companion object {
        /** Messages of one conversation that are kept; what the AI knows of older ones is in its notes. */
        private const val MAX = 1_000
        /** Hints and notes TUC adds under an answer: for the eye, not the ear and not the AI. */
        internal val NOT_SAID = Regex("(?m)^(↗ .*|\\((?:Say|Sabihin ang) \".*|READING ▸.*)$")
        /** How long the chat screen, and the panel, take to be gone from the screen. */
        private const val SCREEN_MS = 650L
        private const val PANEL_MS = 200L
    }
}

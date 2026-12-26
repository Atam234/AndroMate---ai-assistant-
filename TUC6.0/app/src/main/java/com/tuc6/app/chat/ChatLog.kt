package com.tuc6.app.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import com.tuc6.app.tuc
import com.tuc6.core.web.Extras
import com.tuc6.core.web.Rich
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The one conversation with Jarvis, whoever adds to it: the chat screen in the app, the wake word
 * in any other app, the agent's progress. Kept on the phone (the last 300 messages) so it is still
 * there when the app opens again. Every change is told to the listeners on the main thread.
 */
class ChatLog(private val ctx: Context) {
    enum class Who { USER, TUC, SYSTEM }
    enum class State { IDLE, LISTENING, THINKING, ACTING, LIVE }

    inner class Msg internal constructor(val id: Long, val who: Who, text: String, val time: Long) {
        /** TUC's own sentences appear in the language you speak ([TucApp.phrase]); the AI's already are. */
        var text: String = if (who == Who.TUC) ctx.tuc.phrase(text) else text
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
        /** What it says, without the signs for pictures and sources. */
        val plain: String get() = if (who == Who.TUC) Rich.plain(text) else text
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
    }

    interface Listener {
        /** [m] changed or was added; null: everything changed (cleared). */
        fun onChat(m: Msg?)
        /** Only [state], [status], [live], [heard] or [level] changed. */
        fun onState()
    }

    private val list = mutableListOf<Msg>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())
    private val file = File(ctx.filesDir, "chat.json")
    private var nextId = 1L

    val messages: List<Msg> get() = synchronized(list) { list.toList() }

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

    init { load() }

    fun listen(l: Listener) { listeners += l }
    fun unlisten(l: Listener) { listeners -= l }

    fun add(who: Who, text: String): Msg {
        val m = Msg(nextId++, who, text, System.currentTimeMillis())
        synchronized(list) { list += m; while (list.size > MAX) list.removeAt(0) }
        tell(m)
        return m
    }

    fun has(m: Msg) = synchronized(list) { m in list }

    /** Takes [m] out again (it turned out that there was nothing to say). */
    fun remove(m: Msg) { synchronized(list) { list.remove(m) }; tell(null) }

    fun setReplay(m: Msg, index: Int) { m.replay = index; tell(m) }

    /** A question with yes/no buttons; [onAnswer] runs once, on the main thread. */
    fun ask(text: String, onAnswer: (Boolean) -> Unit): Msg = add(Who.TUC, text).also { it.question = onAnswer; tell(it) }

    fun answer(m: Msg, yes: Boolean) {
        val cb = m.question ?: return
        m.question = null; m.answered = yes
        tell(m)
        cb(yes)
    }

    /** Asks which of [options] is meant; [onPick] runs once, on the main thread, with null for none of them. */
    fun choose(text: String, options: List<String>, onPick: (String?) -> Unit): Msg = add(Who.TUC, text).also { it.choices = options; it.pick = onPick; tell(it) }

    /** The question of [choose] that still waits: only while it is the last thing that was said. */
    val choice: Msg? get() = messages.lastOrNull { it.who != Who.SYSTEM }?.takeIf { it.pick != null }

    fun pick(m: Msg, option: String?) {
        val cb = m.pick ?: return
        m.pick = null; m.picked = option.orEmpty()
        tell(m)
        cb(option)
    }

    fun setStatus(s: String) { status = s; tellState() }
    fun setLive(on: Boolean) { live = on; tellState() }

    fun clear() {
        synchronized(list) { list.clear() }
        tell(null)
    }

    /** The last turns (question → answer) for a follow-up like "e yung isa pa?". */
    fun history(max: Int = 6): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val all = messages
        for (i in all.indices) if (all[i].who == Who.USER) {
            val a = all.drop(i + 1).firstOrNull { it.who != Who.SYSTEM } ?: continue
            if (a.who == Who.TUC && !a.text.startsWith("⟳")) out += all[i].text to a.plain
        }
        return out.takeLast(max)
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

    private val saver = Runnable { save() }

    private fun tell(m: Msg?) {
        if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it.onChat(m) } else main.post { listeners.forEach { it.onChat(m) } }
        main.removeCallbacks(saver); main.postDelayed(saver, 1500)
    }

    private fun tellState() {
        if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it.onState() } else main.post { listeners.forEach { it.onState() } }
    }

    private fun changed(m: Msg) = tell(m)

    private fun save() {
        val arr = JSONArray()
        for (m in messages) if (!m.text.startsWith("⟳")) arr.put(JSONObject().put("w", m.who.name).put("t", m.text).put("at", m.time).put("l", m.link).apply { m.memory?.let { put("m", it) }; if (!m.extras.empty) put("x", m.extras.encode()) })
        Thread { runCatching { file.writeText(arr.toString()) } }.start()
    }

    private fun load() {
        val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return
        synchronized(list) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list += Msg(nextId++, runCatching { Who.valueOf(o.getString("w")) }.getOrDefault(Who.SYSTEM), o.getString("t"), o.optLong("at")).also { it.link = o.optString("l"); if (o.has("m")) it.memory = o.getString("m"); if (o.has("x")) it.extras = Extras.decode(o.getString("x")).settled() }
            }
        }
    }

    companion object {
        private const val MAX = 300
        /** How long the chat screen, and the panel, take to be gone from the screen. */
        private const val SCREEN_MS = 650L
        private const val PANEL_MS = 200L
    }
}

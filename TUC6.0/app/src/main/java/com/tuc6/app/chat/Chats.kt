package com.tuc6.app.chat

import android.content.Context
import android.util.AtomicFile
import com.tuc6.core.talk.Across
import com.tuc6.core.talk.NoteTaker
import com.tuc6.core.talk.Notes
import com.tuc6.core.talk.Turn
import com.tuc6.core.talk.Window
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.SoftReference
import java.util.concurrent.Executors

/** One conversation with Jarvis. What it says is guarded by its [list]. */
class Chat(val id: Long) {
    internal val list = mutableListOf<ChatLog.Msg>()
    /** What the notes call it; until there are any, its first words. */
    @Volatile var title = ""
    /** What is kept of its older part, once it no longer fits beside a question. */
    @Volatile var notes = Notes()
    /** How full its window is; worked out in the background. */
    @Volatile var fill = Window.Fill(0f, 0, 0)

    val messages: List<ChatLog.Msg> get() = synchronized(list) { list.toList() }
    val empty: Boolean get() = synchronized(list) { list.isEmpty() }
    val turns: List<Turn> get() = turns(messages)
    val name: String get() = title.ifBlank { NoteTaker.title(turns) }.ifBlank { "Conversation" }

    companion object {
        /** What was asked, each with all that was answered to it. What still waits for its answer is not in it. */
        internal fun turns(all: List<ChatLog.Msg>): List<Turn> {
            val out = mutableListOf<Turn>()
            var q: ChatLog.Msg? = null
            val a = StringBuilder()
            fun end() { q?.let { out += Turn(it.id, it.told, a.toString(), it.time) }; a.setLength(0); q = null }
            for (m in all) when (m.who) {
                ChatLog.Who.USER -> { end(); if (m.text.isNotBlank()) q = m }
                ChatLog.Who.TUC -> if (q != null) m.told.let { if (it.isNotBlank()) { if (a.isNotEmpty()) a.append('\n'); a.append(it) } }
                ChatLog.Who.SYSTEM -> Unit
            }
            end()
            if (out.lastOrNull()?.jarvis?.isBlank() == true) out.removeAt(out.lastIndex)
            return out
        }
    }
}

/**
 * All conversations, each in a file of the app that no other app can read and that is in no backup.
 * Every file is written whole or not at all, one after the other on a thread of its own.
 */
class Chats(ctx: Context) {
    /** A conversation in the list: enough to show it without reading it. */
    data class Entry(val id: Long, val title: String, val began: Long, val at: Long, val count: Int, val last: String)

    private val dir = File(ctx.filesDir, "chats").apply { mkdirs() }
    private val index = AtomicFile(File(dir, "index.json"))
    private val old = File(ctx.filesDir, "chat.json")
    private val writer = Executors.newSingleThreadExecutor()

    /** The latest first. */
    @Volatile var entries: List<Entry> = emptyList()
        private set
    /** The one that was open last. */
    @Volatile var current = 0L
        private set

    private fun file(id: Long) = AtomicFile(File(dir, "$id.json"))

    /** Reads the list, and the conversation that was open last; [read] makes a conversation of its file. What an older TUC kept (one conversation) becomes the first of them. */
    fun start(read: (Long, JSONObject) -> Chat, json: (Chat) -> JSONObject): Chat? {
        val o = runCatching { JSONObject(index.readFully().decodeToString()) }.getOrNull()
        if (o != null) {
            current = o.optLong("current")
            entries = o.getJSONArray("chats").let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Entry(it.getLong("id"), it.optString("title"), it.optLong("began"), it.optLong("at"), it.optInt("count"), it.optString("last")) } } }
        } else {
            // The list is lost, not the conversations.
            entries = dir.listFiles().orEmpty().mapNotNull { f -> f.name.removeSuffix(".json").toLongOrNull()?.let { id -> load(id, read) } }.filterNot { it.empty }.map(::entry).sortedByDescending { it.at }
            current = entries.firstOrNull()?.id ?: 0
        }
        if (entries.isEmpty() && old.isFile) runCatching {
            val all = JSONArray(old.readText())
            if (all.length() > 0) read(all.getJSONObject(0).optLong("at").coerceAtLeast(1), JSONObject().put("msgs", all)).let { c -> current = c.id; save(c, json); writer.execute { if (file(c.id).baseFile.isFile) old.delete() }; return c }
        }
        return load(current, read)
    }

    fun load(id: Long, read: (Long, JSONObject) -> Chat): Chat? = runCatching { read(id, JSONObject(file(id).readFully().decodeToString())) }.getOrNull()

    /** [c] as it is when its turn to be written comes. */
    fun save(c: Chat, json: (Chat) -> JSONObject) {
        if (c.empty) return
        entries = (entries.filter { it.id != c.id } + entry(c)).sortedByDescending { it.at }
        writer.execute {
            if (entries.none { it.id == c.id }) return@execute // deleted meanwhile
            put(file(c.id), json(c).toString())
            for (e in entries.drop(MOST)) { file(e.id).delete(); entries = entries - e }
            list()
        }
    }

    fun open(id: Long) { if (current != id) { current = id; writer.execute { list() } } }

    fun delete(ids: Set<Long>) {
        entries = entries.filter { it.id !in ids }
        read.keys.removeAll(ids)
        writer.execute { for (i in ids) file(i).delete(); list() }
    }

    private fun entry(c: Chat): Entry {
        val all = c.messages.filter { it.who != ChatLog.Who.SYSTEM }
        val any = c.messages
        return Entry(c.id, c.name, any.firstOrNull()?.time ?: 0, any.lastOrNull()?.time ?: 0, all.size, all.lastOrNull { it.told.isNotBlank() }?.told.orEmpty().replace(Regex("\\*\\*|`|(?m)^\\s*(?:- |#+ )"), "").replace(Regex("\\s+"), " ").trim().take(160))
    }

    private fun list() {
        val a = JSONArray()
        for (e in entries) a.put(JSONObject().put("id", e.id).put("title", e.title).put("began", e.began).put("at", e.at).put("count", e.count).put("last", e.last))
        put(index, JSONObject().put("current", current).put("chats", a).toString())
    }

    private fun put(f: AtomicFile, text: String) = runCatching { val o = f.startWrite(); try { o.write(text.encodeToByteArray()); f.finishWrite(o) } catch (e: java.io.IOException) { f.failWrite(o) } }

    // ---- looking through them ----------------------------------------------------------------------------

    private val read = java.util.concurrent.ConcurrentHashMap<Long, Pair<Long, SoftReference<Across.Talk>>>()

    /** What was said in them, but for [except]; only those that were going on in [span]. Reads files: not on the main thread. */
    fun talks(span: LongRange?, except: Long, parse: (Long, JSONObject) -> Chat): List<Across.Talk> = entries.filter { it.id != except && (span == null || it.began <= span.last && it.at >= span.first) }.mapNotNull { e ->
        read[e.id]?.takeIf { it.first == e.at }?.second?.get()
            ?: load(e.id, parse)?.let { Across.Talk(e.id, e.title, e.at, it.turns) }?.also { read[e.id] = e.at to SoftReference(it) }
    }

    /** Waits until all is on the phone (tests, and before the app may be ended). */
    internal fun settle() { writer.submit {}.get() }

    private companion object { const val MOST = 500 }
}

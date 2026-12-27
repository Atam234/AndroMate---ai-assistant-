package com.tuc6.app

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.chat.HistoryActivity
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.talk.Tokens
import com.tuc6.core.talk.Window
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Conversations of any length are followed to their end, and every one of them stays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class HistoryAppTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app get() = ctx.tuc
    private val log get() = app.chat
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var ai = "Opo."
    @Volatile private var notes: String? = "TITLE: Solar para sa bahay\nABOUT:\n- Gusto niya ng solar sa bahay\nFACTS:\n- Panel: ₱7,800 ang isa"
    private val noted get() = asked.filter { "You keep the notes" in it }
    private val questions get() = asked.filter { "You keep the notes" !in it }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().substringBefore('?').endsWith("/models")) return MockResponse().setResponseCode(500)
                val body = JSONObject(request.body.readUtf8())
                val words = StringBuilder()
                fun walk(o: Any?) { when (o) { is JSONObject -> o.keys().forEach { k -> if (k == "text") words.append(o.get(k)).append('\n') else walk(o.get(k)) }; is JSONArray -> for (i in 0 until o.length()) walk(o.get(i)) } }
                walk(body)
                asked += words.toString()
                val say = if ("You keep the notes" in words) notes ?: return MockResponse().setResponseCode(503) else ai
                val json = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":${JSONObject.quote(say)}}]}}]}"
                return if ("alt=sse" in request.path.orEmpty()) MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $json\r\n\r\n") else MockResponse().setBody(json)
            }
        }
        server.start()
        GeminiSetup.server = "http://127.0.0.1:${server.port}"
        app.settings.brain = ProviderConfig(ProviderKind.GEMINI, GeminiSetup.server, "AQ.k", "gemini-3.8-flash")
        app.settings.spokeTagalog = null
        log.deleteAll(); app.memories.clear()
    }

    @After fun stop() { log.deleteAll(); server.shutdown(); GeminiSetup.server = GeminiModels.BASE_URL }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) { check(System.currentTimeMillis() < end) { "never happened: $what; ${log.messages.takeLast(6).map { it.text.take(120) }}" }; Thread.sleep(15); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
    }
    private val replies get() = log.messages.filter { it.who == ChatLog.Who.TUC }
    private fun say(s: String): ChatLog.Msg {
        val before = replies.size
        app.jarvis.send(s)
        waitFor("a reply to $s") { replies.size > before && log.state == ChatLog.State.IDLE && replies.none { it.text.startsWith("⟳") } }
        return replies.last()
    }
    private fun said(vararg t: String) = t.forEachIndexed { i, s -> log.add(if (i % 2 == 0) ChatLog.Who.USER else ChatLog.Who.TUC, s) }
    private val long = "Depende ito sa laki ng bubong, sa sikat ng araw at sa gamit ninyo sa gabi. ".repeat(12)
    private fun solar(n: Int) { said("Magkano ang solar panel na 550 watts?", "₱7,800 ang isa sa Cebu."); for (i in 2..n) said("Tanong bilang $i tungkol sa bubong", "Sagot $i. $long") }
    private fun View.all(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
    private fun texts(a: android.app.Activity) = a.window.decorView.all().filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }

    @Test fun aLongTalkIsFoldedIntoNotesOnceAndNothingIsForgotten() {
        solar(24)
        waitFor("the notes") { log.chat.notes.text.isNotBlank() }
        assertEquals("Solar para sa bahay", log.chat.name)
        assertTrue(noted.single(), "₱7,800" in noted.single() && "Sagot 23" !in noted.single())
        waitFor("the gauge") { log.chat.fill.noted > 10 && log.chat.fill.part < 0.7f }
        ShadowLooper.idleMainLooper(10, TimeUnit.SECONDS); Thread.sleep(150)
        assertEquals("once is enough", 1, noted.size)
        say("magkano ulit ang solar panel?")
        val q = questions.single()
        for (w in listOf("Notes on the earlier part", "Gusto niya ng solar sa bahay", "word for word", "User: Magkano ang solar panel na 550 watts?", "Sagot 24.", "The user says now: magkano ulit ang solar panel?")) assertTrue("$w in $q", w in q)
        assertTrue("the talk keeps to its room", Tokens.of(q.substringAfter("Notes on the earlier part").substringBefore("The user says now")) < Window.CHAT * 1.1)
        // All of it, notes too, is there after a restart.
        log.settle()
        val again = ChatLog(ctx).chat
        assertEquals(log.chat.id, again.id); assertEquals(log.chat.notes, again.notes); assertEquals(log.messages.map { it.id to it.text }, again.messages.map { it.id to it.text })
    }

    @Test fun withoutTheAiItGoesOnAllTheSame() {
        notes = null
        solar(24)
        waitFor("it was tried") { noted.isNotEmpty() }
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS); Thread.sleep(300) // other models are tried once each
        val tries = noted.size
        say("magkano ulit ang solar panel?")
        val q = questions.last()
        assertTrue(q, "₱7,800" in q && "They said: Tanong bilang 3" in q && "Sagot 24." in q)
        ShadowLooper.idleMainLooper(30, TimeUnit.SECONDS); Thread.sleep(100)
        assertEquals("not over and over", tries, noted.size)
    }

    @Test fun theLastWordsGoAlongWholeAndDoneThingsAreMarkedAsDone() {
        said("buksan ang YouTube", "⚡ Opened YouTube.", "nasaan ang search?", "Here it is.\n\n↗ tap to point again")
        say("salamat")
        val q = questions.single()
        val before = q.substringAfter("Said before").substringBefore("The user says now")
        assertTrue(before, "[done on the phone: Binuksan ko na ang YouTube.]" in before && "[pointed at it on the screen] Ito po." in before && "↗" !in before && "⚡" !in before)
        // Secrets that were typed do not go along again.
        log.fresh(); asked.clear()
        said("ang password ko ay kuting", "Hindi ko itatago iyan.")
        say("ano ang ulam?")
        assertTrue(questions.single(), "password ko ay •••" in questions.single() && "kuting" !in questions.single())
    }

    @Test fun aNewChatKeepsTheOldOne() {
        said("Kailan ang flight ko sa Palawan?", "Enero 5, alas-nuwebe.")
        val first = log.chat.id
        val screen = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
        waitFor("its name on top") { texts(screen).any { it == "Kailan ang flight ko sa Palawan" } && texts(screen).any { it.startsWith("CONTEXT") } }
        screen.window.decorView.all().first { it.contentDescription == "New chat" }.performClick()
        assertTrue(log.messages.isEmpty() && log.chat.id != first)
        waitFor("an empty page") { texts(screen).none { "Enero 5" in it } }
        assertEquals(listOf("Kailan ang flight ko sa Palawan"), log.chats.map { it.title })
        // Of the old one nothing goes along, unless it is asked about.
        say("kumusta?")
        assertFalse(questions.last(), "Enero 5" in questions.last())
        say("ano ang pinag-usapan natin tungkol sa flight sa Palawan?")
        assertTrue(questions.last(), "From another conversation with them, \"Kailan ang flight ko sa Palawan\"" in questions.last() && "Enero 5, alas-nuwebe." in questions.last())
        say("ano ang sinabi ko tungkol sa kotse?")
        assertTrue(questions.last(), "never make it up" in questions.last())
        // And opened again it goes on where it was, on the page too.
        assertTrue(log.open(first)); ShadowLooper.idleMainLooper()
        assertTrue("${texts(screen)}", texts(screen).any { "Enero 5" in it } && texts(screen).none { it == "kumusta?" })
        assertEquals(2, log.chats.size)
        screen.finish()
    }

    @Test fun anAnswerStillOnItsWayGoesToItsOwnChat() {
        val slow = log.add(ChatLog.Who.USER, "tanong").let { log.add(ChatLog.Who.TUC, "⟳ …") }
        val first = log.chat.id
        log.fresh(); said("bago", "ito")
        slow.text = "Ang sagot."
        assertTrue(log.has(slow) && log.messages.none { it === slow })
        log.settle()
        assertTrue("Ang sagot." in File(ctx.filesDir, "chats/$first.json").readText())
        assertTrue(log.open(first)); assertEquals("Ang sagot.", log.messages.last().text)
    }

    @Test fun whatIsSaidAboutTheChats() {
        said("Magkano ang solar panel?", "₱7,800 ang isa.")
        val solar = log.chat.id
        app.jarvis.send("bagong chat")
        waitFor("a new chat") { log.messages.isEmpty() }
        said("Paano magluto ng adobo?", "Igisa ang bawang.")
        val adobo = log.chat.id
        app.jarvis.send("ituloy natin ang usapan natin tungkol sa solar panel")
        waitFor("it is open again") { log.chat.id == solar }
        assertEquals("nothing of this needed the AI", 0, asked.size)
        assertEquals("Wala akong nahanap na dating usapan tungkol sa \"kotse\".", say("ituloy natin ang usapan natin tungkol sa kotse").text)
        // Taken along into a new one.
        app.jarvis.send("ituloy natin ito sa bagong chat")
        waitFor("a new one that knows") { log.chat.id !in listOf(solar, adobo) && "₱7,800" in log.chat.notes.text }
        say("alin ang mas mura?")
        assertTrue(questions.last(), "goes on from an earlier conversation" in questions.last() && "₱7,800" in questions.last())
        // Deleted only after a yes.
        val third = log.chat.id
        fun ask() { app.jarvis.send("burahin mo ang usapan natin"); waitFor("it asks") { log.messages.lastOrNull()?.question != null } }
        ask(); assertTrue(log.messages.last().text, "Buburahin ko po ba ang usapang ito" in log.messages.last().text)
        app.jarvis.send("hindi"); waitFor("kept") { log.messages.last().text == "Sige po, hindi ko buburahin." }
        assertEquals(third, log.chat.id)
        ask(); app.jarvis.send("oo"); waitFor("gone") { log.messages.isEmpty() }
        assertNotEquals(third, log.chat.id)
        log.settle(); assertFalse(File(ctx.filesDir, "chats/$third.json").exists())
        assertEquals(setOf(solar, adobo), log.chats.map { it.id }.toSet())
    }

    @Test fun theListIsSearchedSharedAndEmptied() {
        said("Kailan ang flight ko sa Palawan?", "Enero 5, alas-nuwebe."); val flight = log.chat.id
        log.fresh(); said("Paano magluto ng adobo?", "Igisa ang bawang.")
        app.jarvis.send("ipakita ang mga dati nating usapan tungkol sa palawan")
        waitFor("the list") { shadowOf(app).peekNextStartedActivity() != null }
        val i = shadowOf(app).nextStartedActivity
        assertEquals(HistoryActivity::class.java.name, i.component!!.className)
        val a = Robolectric.buildActivity(HistoryActivity::class.java, i).setup().get()
        waitFor("one found") { texts(a).any { it == "1 chat found" } }
        assertTrue("${texts(a)}", texts(a).any { "flight ko sa Palawan" in it } && texts(a).none { "Igisa" in it })
        a.window.decorView.all().filterIsInstance<EditText>().first().setText("")
        waitFor("both again") { texts(a).any { it == "2 chats, the latest first" } }
        // Shared: a page of notes, without the AI when it does not answer.
        notes = null
        a.window.decorView.all().filterIsInstance<TextView>().first { it.text.toString().equals("Share notes", true) }.performClick()
        waitFor("the page") { shadowOf(app).peekNextStartedActivity() != null }
        @Suppress("DEPRECATION") val sent = shadowOf(app).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, sent.action)
        assertTrue(sent.getStringExtra(Intent.EXTRA_TEXT)!!, sent.getStringExtra(Intent.EXTRA_TEXT)!!.let { it.startsWith("# Paano magluto ng adobo\n") && "**Jarvis:** Igisa ang bawang." in it })
        // One is deleted with a second tap, all with two.
        fun cross() = a.window.decorView.all().first { it.contentDescription?.toString().orEmpty().let { d -> d.endsWith("Kailan ang flight ko sa Palawan") && "elete" in d } }
        cross().performClick(); assertEquals(2, log.chats.size)
        cross().performClick(); assertTrue(log.chats.none { it.id == flight })
        fun wipe() = a.window.decorView.all().filterIsInstance<TextView>().first { it.text.contains("delete all", true) }
        wipe().performClick(); assertEquals(1, log.chats.size); wipe().performClick(); assertTrue(log.chats.isEmpty())
        log.settle(); assertEquals(listOf("index.json"), File(ctx.filesDir, "chats").list()!!.toList())
        a.finish()
    }

    @Test fun theOneChatOfAnOlderTucIsNotLost() {
        log.settle()
        File(ctx.filesDir, "chats").deleteRecursively()
        val old = File(ctx.filesDir, "chat.json")
        old.writeText(JSONArray().put(JSONObject().put("w", "USER").put("t", "Sino si Rizal?").put("at", 1000L).put("l", "")).put(JSONObject().put("w", "TUC").put("t", "Bayani ng Pilipinas.").put("at", 1000L).put("l", "")).toString())
        val l = ChatLog(ctx)
        assertEquals(listOf("Sino si Rizal?", "Bayani ng Pilipinas."), l.messages.map { it.text })
        assertEquals("Sino si Rizal", l.chats.single().title)
        l.settle(); assertFalse(old.exists())
        assertEquals("Bayani ng Pilipinas.", ChatLog(ctx).messages.last().text)
        // The list lost: the conversations are not.
        File(ctx.filesDir, "chats/index.json").delete()
        assertEquals("Sino si Rizal", ChatLog(ctx).chats.single().title)
    }
}

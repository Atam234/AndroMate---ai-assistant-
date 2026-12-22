package com.tuc6.app.access

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect as ARect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.TextView
import com.tuc6.app.agent.PhoneHands
import com.tuc6.app.live.AudioIO
import com.tuc6.app.live.GeminiLive
import com.tuc6.app.Settings
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.overlay.AgentBar
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.MarkView
import com.tuc6.app.tuc
import com.tuc6.app.util.Images
import com.tuc6.app.tour.TourPlayer
import com.tuc6.app.vision.OnDeviceEyes
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.tour.Tour
import com.tuc6.core.tour.TourIntent
import com.tuc6.app.read.Reader
import com.tuc6.app.voice.Names
import com.tuc6.app.voice.Voice
import com.tuc6.app.wake.WakeEar
import com.tuc6.core.agent.AgentAction
import com.tuc6.core.agent.AgentEvent
import com.tuc6.core.agent.AgentLoop
import com.tuc6.core.agent.AgentPhone
import com.tuc6.core.agent.AgentResult
import com.tuc6.core.agent.AgentStep
import com.tuc6.core.agent.ArrowIntent
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.RiskPolicy
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.Target
import com.tuc6.core.agent.Settle
import com.tuc6.core.agent.Wake
import com.tuc6.core.hear.Hearing
import com.tuc6.core.lesson.LessonRunner
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.read.PageText
import com.tuc6.core.read.ReadIntent
import com.tuc6.core.read.Reading
import com.tuc6.core.snap.Follow
import com.tuc6.core.vision.FramePacer
import com.tuc6.core.vision.ImageBudget
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withContext

/**
 * TUC's eyes and hands over every app. The chat lives in the app ([com.tuc6.app.chat.ChatActivity]);
 * from there, or by the wake word ("Jarvis, ...") in any app, questions get answers and HUD marks
 * over the app behind, and orders ("buksan ang YouTube...") go to the agent, which does them step
 * by step, asks before anything that sends, pays, deletes or calls, and stops on STOP.
 */
class TucAccessibilityService : AccessibilityService() {

    /** A screen look: the frame the model sees, its scale from screen pixels, and the bitmap for hashing. */
    class Captured(val frame: Frame, val k: Float, val bitmap: Bitmap)

    /** An error in one answer is reported in the chat; it must never crash the app and turn TUC off. */
    private val oops = CoroutineExceptionHandler { _, t ->
        android.util.Log.e("TUC", "uncaught", t)
        tuc.recordError(t)
        runCatching { chat.state = ChatLog.State.IDLE; agentBar.dismiss(); chat.add(ChatLog.Who.SYSTEM, "⚠ Error: ${t.message?.take(140)}") }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + oops)
    /** Listens for the wake name while TUC is on (Settings ▸ wake). */
    private lateinit var ear: WakeEar
    val earOrNull: WakeEar? get() = if (::ear.isInitialized) ear else null
    private val prefWatcher = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key.startsWith("wake.")) applyWakeSettings()
    }
    private lateinit var wm: WindowManager
    private lateinit var root: FrameLayout
    private lateinit var marks: MarkView
    private lateinit var caption: TextView
    private val chat: ChatLog get() = tuc.chat
    private lateinit var voice: Voice
    private val eyes by lazy { OnDeviceEyes() }
    private var job: Job? = null
    private var last: Captured? = null
    /** The chat so far, for follow-up questions. */
    private val history = mutableListOf<Pair<String, String>>()
    /** Every answer's marks, so tapping it in the chat points again. */
    private val answers = mutableListOf<Pair<List<PlacedMark>, Float>>()
    /** The last question asked about the screen, for "look closer". */
    private var lastQuestion: String? = null
    private var lesson: LessonRunner? = null
    private var refreshJob: Job? = null
    private var followJob: Job? = null
    /** Set by scroll and content events: the follower looks again only when the screen moved. */
    @Volatile private var screenMoved = false
    /** The scale of the marks now on screen (frame pixels per screen pixel). */
    private var shownK = 1f
    private var lastRefresh = 0L
    private var live: GeminiLive? = null
    private var liveMsg: ChatLog.Msg? = null
    private var audio: AudioIO? = null
    private var liveLoop: Job? = null
    private lateinit var agentBar: AgentBar
    private val hands by lazy { PhoneHands(this) }
    private val quickHands by lazy { com.tuc6.app.agent.QuickHands(this) { this } }
    private var agentCancel: AtomicBoolean? = null
    /** An order the agent paused on to ask the user something; the next chat message answers it. */
    private var pendingGoal: String? = null

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WindowManager::class.java)
        voice = Voice(this)
        addOverlay()
        agentBar = AgentBar(this, wm, onRead = { reader.command(it) }, onStop = ::stopAgent)
        status("TUC ▸ ONLINE", "Open TUC6.0 to chat, or say \"${tuc.settings.wakeName}\".")
        ear = WakeEar(this, object : WakeEar.Callbacks {
            override fun onSpotted() = onWakeHeard()
            override fun onLost() = onWakeLost()
            override fun onHeard(command: String) = onWake(command)
        })
        tuc.settings.watch(prefWatcher)
        tuc.jarvis.applyWake() // the app's own ear lets go of the microphone; this one takes over
        applyWakeSettings()
    }

    override fun onDestroy() {
        // Turning the service off and on can destroy the old copy after the new one connected:
        // only forget it if it is still this one, or the app and the wake word lose TUC.
        if (instance === this) instance = null
        stopLive()
        if (::ear.isInitialized) ear.release()
        if (instance == null) tuc.jarvis.applyWake() // Jarvis keeps hearing you without Accessibility
        tuc.settings.unwatch(prefWatcher)
        agentCancel?.set(true)
        if (::voice.isInitialized) reader.stop(silent = true)
        if (::agentBar.isInitialized) agentBar.dismiss()
        if (::marks.isInitialized) marks.clear()
        scope.cancel()
        voice.release()
        chat.state = ChatLog.State.IDLE
        runCatching { wm.removeView(root) }
        super.onDestroy()
    }

    fun refreshVoice() { if (::voice.isInitialized) voice.refresh() }

    override fun onInterrupt() { voice.stop() }

    // ---- chat --------------------------------------------------------------------------------------

    /**
     * Typed (or said) in the chat screen. A lesson's "next"/"stop" go to the lesson; the rest is
     * routed the in-app way: questions are answered in words unless pointing is asked for.
     */
    fun fromApp(text: String, spoken: Boolean = false) {
        val word = text.lowercase().trim().trimEnd('.', '!')
        if (lesson != null && word in SKIP) { chat.add(ChatLog.Who.USER, text); chat.close(); nextStep(); return }
        if (lesson != null && word in STOP) { lesson = null; marks.clear(); chat.add(ChatLog.Who.USER, text); chat.add(ChatLog.Who.SYSTEM, "LESSON ▸ STOPPED"); return }
        route(text, spoken, inApp = true)
    }

    /** Question → point; order → agent. "Jarvis, ..." is always an order; stop words stop it. */
    private fun route(text: String, spoken: Boolean, inApp: Boolean = false) {
        val word = text.lowercase().trim().trimEnd('.', '!')
        if (word in STOP && agentCancel != null) { stopAgent(); return }
        val said = Wake.command(text, tuc.settings.wakeName)?.takeIf { it.isNotBlank() } ?: text
        if (tuc.jarvis.readerTook(said)) return
        if (reader.running) {
            ReadIntent.command(said)?.let { chat.add(ChatLog.Who.USER, said); reader.command(it); return }
            // "Jarvis, lakasan ang volume" in the middle of it: done, and the reading goes on. Anything bigger ends it.
            if (QuickCommand.parse(said).let { it == null || it is QuickCommand.Global || it is QuickCommand.OpenApp }) reader.stop()
        }
        if (ArrowIntent.clears(said) && marks.current.isNotEmpty()) { chat.add(ChatLog.Who.USER, said); marks.clear(); chat.add(ChatLog.Who.TUC, "Arrows cleared."); return }
        ReadIntent.parse(said)?.let { if (it.what == ReadIntent.What.ANSWER) tuc.jarvis.readAnswer(said) else readScreen(said, it.whole); return }
        if (player.running) TourIntent.command(said)?.let { chat.add(ChatLog.Who.USER, said); player.command(it); return }
        // "Isa-isahin mo ang nasa screen": point at everything, one by one (never an order for the agent).
        if (TourIntent.asksForTour(said)) { screenTour(said, spoken); return }
        if (com.tuc6.core.agent.TucBrain.wantsCloserLook(said)) lastQuestion?.let { ask(it, spoken, closer = true); return }
        val pending = pendingGoal
        // Flashlight, volume, alarm, "tawagan si Mama", "buksan ang YouTube": done at once, no AI.
        if (pending == null && agentCancel == null && lesson == null) QuickCommand.parse(said)?.let { quick(it, said, spoken); return }
        val mode = if (inApp) Router.inApp(said, ::onPhone) else Router.route(said)
        when {
            pending != null && mode == Router.Mode.DO -> runAgent(pending, spoken, answer = said)
            mode == Router.Mode.DO -> runAgent(said, spoken)
            mode == Router.Mode.CHAT -> tuc.jarvis.chat(said, spoken)
            mode == Router.Mode.TEACH -> teach(said.replace(TEACH_PREFIX, "").trim().ifBlank { said })
            else -> ask(said, spoken)
        }
    }

    /** "Saan ang X" typed in the app points only when X is on this phone (an app or a setting). */
    private fun onPhone(subject: String) = com.tuc6.app.agent.Apps.find(this, subject) != null ||
        Regex("\\b(wi-?fi|bluetooth|data|hotspot|airplane|display|sound|battery|storage|location|notification|settings?|dark mode|nfc|brightness|volume)\\b").containsMatchIn(subject.lowercase())

    /** Waits for the chat screen to finish stepping aside, so TUC sees the app behind it. */
    private suspend fun afterLeaving() {
        val since = android.os.SystemClock.uptimeMillis() - chat.leftAt
        if (since in 0 until LEAVE_MS) delay(LEAVE_MS - since)
    }

    /** Tapping an answer in the chat: step aside and point at its marks again. */
    fun replay(index: Int) {
        val (list, k) = answers.getOrNull(index) ?: return
        chat.close()
        scope.launch { afterLeaving(); show(list, k) }
    }

    // ---- asking --------------------------------------------------------------------------------------

    /**
     * [spoken]: the question came by voice, so the answer is read aloud too. A plain "show me X" that
     * the phone finds by name is answered at once, without the AI; [closer]: the AI looks all the same.
     */
    fun ask(question: String, spoken: Boolean = false, closer: Boolean = false) {
        job?.cancel()
        marks.clear() // the arrows of the last question
        lastQuestion = question
        chat.add(ChatLog.Who.USER, question)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Looking at the screen…")
        chat.close()
        job = scope.launch {
            chat.state = ChatLog.State.THINKING
            afterLeaving()
            try {
                val brain = tuc.brain()
                val tree = treeWithApp()
                val quick = if (closer) null else quickFromTree(question, brain, tree)
                if (quick != null && brain.enough(question, quick.marks)) { found(reply, question, quick.marks, 1f, spoken); return@launch }
                val cap = runCatching { capture(hide = true, live = false, tree, sharp = closer) }.getOrElse { fail(reply, "I cannot see the screen: ${it.message}"); return@launch }
                last = cap
                // The HUD at work while the AI thinks: a sweep runs down the screen, lighting each control it passes.
                marks.scan(cap.frame.elements.filter { it.kind != UiElement.Kind.OCR_WORD }.map { it.bounds }, mappingFor(cap.k))
                // In frame pixels: the tree's quick arrow, or one found now among the words read off the pixels.
                val quickMarks = quick?.marks?.map { it.copy(rect = it.rect.scaledBy(cap.k)) }
                    ?: if (closer) null else brain.quickPoint(question, cap.frame)?.marks?.also { show(it, cap) }
                if (quickMarks != null && brain.enough(question, quickMarks)) { found(reply, question, quickMarks, cap.k, spoken); return@launch }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val ans = brain.ask(question, cap.frame, history.toList())
                        // Some models answer in words only. When the question names a thing, find it anyway,
                        // but only keep an arrow that landed on a real button or word (no guessing).
                        val subject = com.tuc6.core.snap.FastPointer.subject(question)
                        if (ans.marks.isNotEmpty() || quick != null || subject == null) ans
                        else brain.ground(subject, cap.frame)?.takeIf { it.certainty == Certainty.CONFIRMED }
                            ?.let { ans.copy(marks = listOf(it.copy(label = subject.take(40)))) } ?: ans
                    }
                }
                result.onSuccess { a0 ->
                    // The AI marked nothing, or only guessed, while the quick pointer found the very thing: keep that arrow.
                    val a = brain.preferSure(a0, quickMarks)
                    var text = a.speech.ifBlank { if (a.marks.isNotEmpty()) "Here it is." else "I found no answer here." }
                    if (a.marks.isEmpty()) appNotOnScreen(question)?.let { text = "$text\n\n$it is not on this screen. Say \"open $it\" if you want me to open it." }
                    if (a.marks.isNotEmpty()) show(a.marks, cap)
                    history += question to text
                    // Several marks are numbered on the screen: the chat says which number is which.
                    val legend = com.tuc6.core.snap.Mentions.legend(a.marks)
                    val more = if (a.marks.size >= 3) "\n(Say \"one by one\" and I point at each in turn.)" else ""
                    reply.text = if (a.marks.isNotEmpty()) "$text${if (legend.isNotEmpty()) "\n\n$legend$more" else ""}\n\n↗ tap to point again" else text
                    if (a.marks.isNotEmpty()) { answers += a.marks to cap.k; chat.setReplay(reply, answers.lastIndex) }
                    status("TUC ▸ ${if (a.marks.isEmpty()) "ANSWER" else "${a.marks.size} TARGET"}", if (legend.isNotEmpty()) "$text\n$legend" else text)
                    if (spoken || tuc.settings.speak) voice.say(text)
                }.onFailure { e ->
                    val why = LlmErrors.friendly(e, tuc.settings.brain.model)
                    if (quickMarks.isNullOrEmpty()) { fail(reply, why); return@onFailure }
                    // No AI, but the phone found something itself: that arrow stays.
                    show(quickMarks, cap)
                    found(reply, question, quickMarks, cap.k, spoken)
                }
            } finally {
                marks.stopScan()
                chat.state = if (live != null) ChatLog.State.LIVE else ChatLog.State.IDLE
            }
        }
    }

    /** The phone found it by name, and its marks are already on the screen: say so. */
    private fun found(reply: ChatLog.Msg, question: String, list: List<PlacedMark>, k: Float, spoken: Boolean) {
        val text = if (list.size == 1) "Here is ${list.first().label}." else "I found ${list.size} places: ${list.joinToString(", ") { it.label }.take(120)}."
        history += question to text
        reply.text = "$text\n\n↗ tap to point again. Not it? Say \"look closer\"."
        answers += list to k
        chat.setReplay(reply, answers.lastIndex)
        status("TUC ▸ ${list.size} TARGET", text)
        if (spoken || tuc.settings.speak) voice.say(text)
    }

    // ---- reading the screen aloud ---------------------------------------------------------------------

    private val reader: Reader by lazy {
        Reader(voice, show = ::showLine, caption = { h, b -> agentBar.reading(h, b, paused = reader.paused) }, onEnd = ::readEnded)
    }
    private var readReply: ChatLog.Msg? = null
    /** Go on down the page by itself ("read it all", or "continue" after the first screenful). */
    private var readOn = false
    private var pages = 0
    private var lineJob: Job? = null

    /** "Basahin mo ito": the text of the app in front, from its first line; [whole]: scrolling down to the end. */
    fun readScreen(said: String, whole: Boolean) {
        job?.cancel()
        player.stop(silent = true); reader.stop(silent = true); marks.clear()
        chat.add(ChatLog.Who.USER, said)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Reading the screen…")
        chat.close()
        job = scope.launch {
            chat.state = ChatLog.State.THINKING
            afterLeaving()
            val r = try { Reading(readPage()) } finally { chat.state = if (live != null) ChatLog.State.LIVE else ChatLog.State.IDLE }
            if (r.size == 0) { reply.text = "I see no text to read on this screen."; status("READING ▸ NOTHING", reply.text); voice.say(reply.text); return@launch }
            readReply = reply; readOn = whole; pages = 1
            reply.text = "READING ▸\n${r.text.take(CHAT_TEXT)}"
            reader.start(r, ::pageRead)
        }
    }

    /** What is written on the screen, in reading order, in screen pixels. */
    private suspend fun readPage(): List<PageText.Part> {
        val parts = withContext(Dispatchers.Default) { runCatching { PageText.fromNodes(ScreenEyes.page(this@TucAccessibilityService)) }.getOrDefault(emptyList()) }
        val letters = parts.sumOf { it.text.length }
        if (letters >= ENOUGH_LETTERS) return parts
        // The app gives few labels (a picture, a game, a scanned page): the letters are read off the pixels.
        val shown = agentBar.isShown
        if (shown) agentBar.hideForAWhile(true)
        val cap = try { runCatching { capture(hide = true, live = false, sharp = true) }.getOrNull() } finally { if (shown) agentBar.hideForAWhile(false) } ?: return parts
        val secret = cap.frame.elements.filter { it.password }.map { it.bounds }
        val bar = statusBarHeight() * cap.k
        val lines = cap.frame.elements.filter { e -> e.kind == UiElement.Kind.OCR_LINE && e.bounds.center.y > bar && secret.none { it.contains(e.bounds.center) } }
        val seen = PageText.fromLines(lines).map { it.copy(rect = it.rect.scale(1f / cap.k)) }
        if (seen.sumOf { it.text.length } > letters * 1.3f && !PageText.poor(lines)) return seen
        if (letters > 0) return parts
        val whole = Rect(0f, 0f, cap.frame.width / cap.k, cap.frame.height / cap.k)
        return withContext(Dispatchers.IO) { runCatching { PageText.fromText(tuc.brain().copyText(cap.frame), whole) } }.getOrDefault(seen).ifEmpty { seen }
    }

    /** Every sentence of this screenful is read. [asked]: the user said to go on. */
    private fun pageRead(asked: Boolean) {
        val r = reader.reading ?: return
        if (asked) readOn = true
        job = scope.launch {
            while (chat.isOpen && reader.reading === r) delay(500) // the page waits behind the chat
            if (pages >= MAX_PAGES || !withContext(Dispatchers.Default) { ScreenEyes.canScroll(this@TucAccessibilityService) }) { reader.finish(); return@launch }
            if (!readOn) { reader.wait("READING ▸ MORE BELOW", "There is more below. Say \"continue\" and I read on."); return@launch }
            repeat(2) { // a page can hold only a picture: look one further before giving up
                val before = withContext(Dispatchers.Default) { Settle.signature(ScreenEyes.page(this@TucAccessibilityService)) }
                if (!withContext(Dispatchers.Default) { ScreenEyes.scrollDown(this@TucAccessibilityService) }) return@repeat
                withContext(Dispatchers.IO) { Settle.Watcher(grab = { Settle.signature(ScreenEyes.page(this@TucAccessibilityService)) }, capMs = 1500, giveUpMs = 600).waitAfter(before) }
                pages++
                val added = r.add(readPage())
                if (reader.reading !== r) return@launch // stopped meanwhile
                if (added > 0) { readReply?.text = "READING ▸\n${r.text.take(CHAT_TEXT)}"; reader.goOn(); return@launch }
            }
            reader.finish()
        }
    }

    /** Frames the paragraph being read, and keeps the frame on it when the page is scrolled by hand. */
    private fun showLine(line: Reading.Line) {
        marks.showReading(line.rect.takeUnless { chat.isOpen }, mappingFor(1f))
        lineJob?.cancel()
        screenMoved = false
        lineJob = scope.launch {
            while (isActive && reader.running) {
                delay(FOLLOW_MS)
                if (chat.isOpen) { marks.showReading(null, mappingFor(1f)); screenMoved = true; continue }
                if (!screenMoved) continue
                screenMoved = false
                val at = withContext(Dispatchers.Default) { runCatching { ScreenEyes.page(this@TucAccessibilityService).firstOrNull { it.text.trim() == line.paragraph }?.bounds }.getOrNull() }
                if (reader.running && isActive) marks.showReading(at, mappingFor(1f))
            }
        }
    }

    private fun readEnded(r: Reading, completed: Boolean) {
        lineJob?.cancel()
        agentBar.dismiss()
        marks.clear()
        val text = r.text
        readReply?.text = "READING ▸ ${if (completed) "DONE" else "STOPPED"}\n${text.take(CHAT_TEXT)}" + if (text.length > CHAT_TEXT) "…" else ""
        readReply = null
        status("READING ▸ ${if (completed) "DONE" else "STOPPED"}", if (completed) "That is all of it." else "Say \"read this\" to start again.")
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBarHeight(): Int = resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) resources.getDimensionPixelSize(it) else dp(24) }

    // ---- isa-isahin -----------------------------------------------------------------------------------

    private val player by lazy {
        TourPlayer(voice, render = ::renderTour, caption = { h, b -> agentBar.show(); agentBar.step(h, b) }, onEnd = ::tourEnded)
    }
    private var tourCap: Captured? = null

    /** "Isa-isahin mo ang mga app dito": the AI lists what is on the screen, TUC points at each in turn. */
    private fun screenTour(question: String, spoken: Boolean) {
        job?.cancel()
        player.stop(silent = true)
        chat.add(ChatLog.Who.USER, question)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Going through the screen…")
        chat.close()
        job = scope.launch {
            chat.state = ChatLog.State.THINKING
            afterLeaving()
            try {
                val cap = runCatching { capture(hide = true, live = false) }.getOrElse { fail(reply, "I cannot see the screen: ${it.message}"); return@launch }
                last = cap
                val found = withContext(Dispatchers.IO) { runCatching { tuc.brain().inventory(cap.frame, tourLanguage()) } }
                val list = found.getOrElse { fail(reply, LlmErrors.friendly(it, tuc.settings.brain.model)); return@launch }
                if (list.isEmpty()) { reply.text = "I found nothing to go through on this screen."; return@launch }
                tourCap = cap
                reply.text = "ONE BY ONE ▸ ${list.size}\n" + list.mapIndexed { i, it -> "${i + 1}. ${it.label}" }.joinToString("\n") +
                    "\n\nSay or type: \"next\", \"back\", \"again\" or \"stop\"."
                player.speak = spoken || tuc.settings.speak
                player.start(Tour(list), "${list.size} things on the screen.")
            } finally {
                chat.state = if (live != null) ChatLog.State.LIVE else ChatLog.State.IDLE
            }
        }
    }

    private fun tourLanguage(): String {
        return tuc.settings.language
    }

    private fun renderTour(t: Tour) {
        val cap = tourCap ?: return
        val loc = IntArray(2).also { root.getLocationOnScreen(it) }
        marks.showTour(t.items.map { PlacedMark(MarkShape.ARROW, it.rect, it.label, it.certainty) }, t.index, MarkView.Mapping(1f / cap.k, -loc[0].toFloat(), -loc[1].toFloat()))
    }

    private fun tourEnded(t: Tour, completed: Boolean) {
        tourCap = null
        agentBar.dismiss()
        marks.clear()
        if (completed) {
            status("ONE BY ONE ▸ DONE", "${t.size}: ${t.items.joinToString(", ") { it.label }}")
            if (player.speak) voice.say("That is all ${t.size}.")
        } else chat.add(ChatLog.Who.SYSTEM, "ONE BY ONE ▸ STOPPED")
    }

    /**
     * "Ituro ang Play Store" with the Play Store icon on screen: the arrow appears in milliseconds,
     * straight from the accessibility tree, before any screenshot or AI call. Marks are in screen pixels.
     */
    private fun quickFromTree(question: String, brain: com.tuc6.core.agent.TucBrain, tree: Pair<List<UiElement>, String>?): com.tuc6.core.agent.Answer? {
        val (nodes, pkg) = tree ?: return null
        val m = resources.displayMetrics
        val frame = Frame(FrameSource.SCREEN, m.widthPixels, m.heightPixels, null, nodes, pkg)
        val a = brain.quickPoint(question, frame) ?: return null
        showScreen(a.marks)
        return a
    }

    /** The installed app the question names, when it is not on this screen. */
    private fun appNotOnScreen(question: String): String? {
        val want = com.tuc6.core.snap.FastPointer.subject(question) ?: return null
        val pm = packageManager
        return pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() }
            .firstOrNull { com.tuc6.core.snap.TextMatch.score(want, it) >= 0.85f }
    }

    private fun fail(reply: ChatLog.Msg, msg: String) {
        reply.text = "⚠ $msg"
        status("TUC ▸ ERROR", msg)
    }

    /** [inApp]: asked from the chat screen (answered there unless pointing is asked for). */
    fun askByVoice(inApp: Boolean = chat.isOpen) {
        status("TUC ▸ LISTENING", "Speak after the chime…")
        tuc.jarvis.hear(
            voice, ear,
            onPartial = { status("TUC ▸ LISTENING", "… $it") },
            // Nothing said after the name (or it woke by mistake): no alarm, just say so quietly.
            onNothing = { status("TUC ▸ READY", "$it Call again: \"${tuc.settings.wakeName}\"."); reader.unhold(); tuc.jarvis.unhold() },
        ) { route(it, spoken = true, inApp = inApp) }
    }

    /** Starts, stops or restarts the ear to match the settings (also called when they change). */
    fun applyWakeSettings() {
        if (::ear.isInitialized) ear.follow(tuc.settings, listen = tuc.settings.wakeOn)
    }

    /** The name was caught mid-sentence: light up at once, while the rest of the sentence is heard. */
    fun onWakeHeard() {
        if (agentCancel == null) chat.state = ChatLog.State.LISTENING
        status("${tuc.settings.wakeName.uppercase()} ▸ LISTENING", "…")
    }

    /** It was not the name after all. */
    fun onWakeLost() { if (chat.state == ChatLog.State.LISTENING && agentCancel == null) chat.state = ChatLog.State.IDLE }

    /** The wake word was heard. [command] is what followed it; blank means "listen for it now". */
    fun onWake(command: String) {
        reader.hold(); tuc.jarvis.hold() // called while TUC talks or reads: stop talking and listen
        if (command.isNotBlank()) { ear.resume(); route(Hearing.repair(command, Names.now()), spoken = true); return }
        if (agentCancel != null) { stopAgent(); voice.say("Stopped."); ear.resume(); return } // the name alone while working = stop
        if (voice.speaking) voice.hush()
        chat.state = ChatLog.State.LISTENING
        status("${tuc.settings.wakeName.uppercase()} ▸ LISTENING", "Yes? What can I do?")
        if (tuc.settings.wakeSayReply) { voice.say(REPLIES.random()) { askByVoice() }; return }
        askByVoice() // chimes the moment the microphone is open
    }

    // ---- quick commands: done at once, no screenshot, no AI --------------------------------------

    private fun quick(cmd: QuickCommand, said: String, spoken: Boolean) {
        job?.cancel()
        chat.add(ChatLog.Who.USER, said)
        // Home, back, a screenshot... act on the app behind the chat, not on the chat itself.
        if (cmd is QuickCommand.Global) chat.close()
        val name = tuc.settings.wakeName.uppercase()
        job = scope.launch {
            chat.state = ChatLog.State.THINKING
            afterLeaving()
            val shot = cmd is QuickCommand.Global && cmd.action == QuickCommand.GlobalAction.SCREENSHOT
            if (shot) { root.visibility = View.INVISIBLE; delay(250) } // not in the picture
            val out = withContext(Dispatchers.IO) {
                runCatching { quickHands.run(cmd) }.getOrElse { com.tuc6.app.agent.QuickHands.Outcome.Done("I could not do it: ${it.message}") }
            }
            if (shot) { delay(700); root.visibility = View.VISIBLE }
            chat.state = if (live != null) ChatLog.State.LIVE else ChatLog.State.IDLE
            when (out) {
                is com.tuc6.app.agent.QuickHands.Outcome.Done -> quickDone(name, out.say, spoken)
                is com.tuc6.app.agent.QuickHands.Outcome.Agent -> runAgent(said, spoken, addUser = false)
                is com.tuc6.app.agent.QuickHands.Outcome.Confirm -> {
                    if (spoken) voice.say(out.question)
                    confirm(out.question) { yes ->
                        if (!yes) { quickDone(name, "OK, I did not do it.", spoken); return@confirm }
                        scope.launch { quickDone(name, withContext(Dispatchers.IO) { runCatching { out.go() }.getOrElse { "I could not do it: ${it.message}" } }, spoken) }
                    }
                }
            }
        }
    }

    /** A yes/no question: in the chat when it is open, else on the HUD strip over the app. */
    private fun confirm(question: String, onAnswer: (Boolean) -> Unit) {
        if (chat.isOpen) { chat.ask("⚠ $question", onAnswer); return }
        agentBar.show()
        agentBar.ask("⚠ CONFIRM", question) { yes -> agentBar.dismiss(); onAnswer(yes) }
    }

    private fun quickDone(name: String, say: String, spoken: Boolean) {
        chat.add(ChatLog.Who.TUC, "⚡ $say")
        status("$name ▸ ⚡ DONE", say)
        if (reader.running) voice.say(say) { reader.unhold() } else if (spoken || tuc.settings.speak) voice.say(say)
    }

    // ---- the agent: does what you order --------------------------------------------------------------

    /** [answer]: the user's reply to the question the agent stopped on. */
    fun runAgent(goal: String, spoken: Boolean, answer: String? = null, addUser: Boolean = true) {
        job?.cancel(); agentCancel?.set(true)
        reader.stop(silent = true)
        pendingGoal = null
        lesson = null; marks.clear()
        if (addUser) chat.add(ChatLog.Who.USER, answer ?: goal)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Working…")
        chat.close()
        val cancel = AtomicBoolean(false).also { agentCancel = it }
        val name = tuc.settings.wakeName.uppercase()
        chat.state = ChatLog.State.ACTING
        agentBar.show()
        agentBar.step("$name ▸ AGENT ▸ START", goal)
        if (spoken) voice.say("On it.")
        val fullGoal = if (answer == null) goal else "$goal\n(The user answered your question: $answer)"
        val hands = AgentHands(cancel, spoken)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { AgentLoop(tuc.client(), hands, tuc.settings.language, tuc.settings.agentMaxSteps).run(fullGoal) { cancel.get() } }
                    .getOrElse { AgentResult(false, LlmErrors.friendly(it, tuc.settings.brain.model), 0) }
            }
            if (cancel.get() && agentCancel !== cancel) return@launch // stopped or replaced: already reported
            agentCancel = null
            finishAgent(goal, result, reply, spoken)
            val at = result.pointAt
            val cap = hands.lastLook
            if (at != null && cap != null) show(listOf(PlacedMark(MarkShape.ARROW, at, result.message.take(40), Certainty.CONFIRMED)), cap)
        }
    }

    private fun finishAgent(goal: String, r: AgentResult, reply: ChatLog.Msg, spoken: Boolean) {
        agentBar.dismiss()
        marks.clear()
        chat.state = if (live != null) ChatLog.State.LIVE else ChatLog.State.IDLE
        val icon = when { r.ok -> "✓"; r.needsUser -> "?"; else -> "⚠" }
        reply.text = "$icon ${r.message}" + if (r.needsUser) "\n\n(Answer here and I carry on.)" else ""
        history += goal to r.message
        if (r.needsUser) { pendingGoal = goal; chat.open() }
        status("${tuc.settings.wakeName.uppercase()} ▸ ${if (r.ok) "DONE" else "STOPPED"}", r.message)
        if (spoken || tuc.settings.speak) voice.say(r.message)
    }

    fun hush() { if (::voice.isInitialized) voice.hush() }

    fun stopAgent() {
        hush()
        if (reader.running) { reader.stop(); return }
        if (player.running) { player.stop(); return }
        val c = agentCancel ?: return
        c.set(true)
        agentCancel = null
        agentBar.dismiss()
        marks.clear()
        chat.state = ChatLog.State.IDLE
        chat.add(ChatLog.Who.SYSTEM, "AGENT ▸ STOPPED BY YOU")
        status("AGENT ▸ STOPPED", "Stopped.")
    }

    /** The agent's eyes and hands on this phone. Called from the agent's background thread. */
    private inner class AgentHands(private val cancel: AtomicBoolean, private val spoken: Boolean) : AgentPhone {
        private var cap: Captured? = null
        val lastLook: Captured? get() = cap
        /** The line of the step being done, shown on its mark. */
        @Volatile private var doing = ""

        override val abilities: String
            get() = if (com.tuc6.app.agent.Privileged.ready()) "${com.tuc6.app.agent.Privileged.via().label} is ON: setting, brightness and volume act directly."
            else "Shizuku/root is OFF: setting opens the right settings screen and you then tap its switch; brightness opens display settings; volume works."

        override fun look(): Frame = runBlocking(Dispatchers.Main) {
            agentBar.hideForAWhile(true)
            try { capture(hide = true, live = false).also { cap = it; last = it }.frame } finally { agentBar.hideForAWhile(false) }
        }

        /** The accessibility tree only, scaled like the last look: no screenshot, no flicker, a few ms. */
        override fun glance(): Frame {
            val c = cap ?: return look()
            val (nodes, pkg) = ScreenEyes.elements(this@TucAccessibilityService)
            return Frame(FrameSource.SCREEN, c.frame.width, c.frame.height, null, nodes.map { it.copy(bounds = it.bounds.scale(c.k)) }, pkg)
        }

        override fun perform(action: AgentAction, frame: Frame): String {
            val c = cap ?: error("no screen yet")
            target(action, frame)?.let { r -> onMain { show(listOf(PlacedMark(MarkShape.ARROW, r, doing.take(40), Certainty.CONFIRMED)), c) }; Thread.sleep(260) }
            if (cancel.get()) return "stopped"
            onMain { agentBar.hideForAWhile(true); marks.clear() }
            val before = Settle.signature(ScreenEyes.elements(this@TucAccessibilityService).first)
            try {
                return hands.perform(action, frame, c.k)
            } finally {
                // Look again the moment the screen has reacted and stopped moving (nus-companion's
                // settle), not after a fixed nap: quick screens are quick, slow pages are waited for.
                // Opening an app or a settings screen can take a second to show anything: wait longer for that.
                val opens = action is AgentAction.OpenApp || action is AgentAction.OpenUrl || action is AgentAction.Setting || action is AgentAction.Brightness
                if (action !is AgentAction.Wait) Settle.Watcher(
                    grab = { Settle.signature(ScreenEyes.elements(this@TucAccessibilityService).first) },
                    capMs = if (opens) 3000 else 1500, giveUpMs = if (opens) 1500 else 500,
                ).waitAfter(before, stale = { cancel.get() })
                onMain { agentBar.hideForAWhile(false) }
            }
        }

        override fun confirm(step: AgentStep, reason: String): Boolean {
            val c = cap
            val latch = CountDownLatch(1)
            var yes = false
            onMain {
                if (c != null) target(step.action, c.frame)?.let { show(listOf(PlacedMark(MarkShape.CIRCLE, it, "?", Certainty.CONFIRMED)), c, forever = true) }
                agentBar.ask("⚠ CONFIRM", "I am about to: $reason" + if (step.say.isNotBlank()) "\n${step.say}" else "") { yes = it; latch.countDown() }
                if (spoken) voice.say("Please confirm: $reason")
            }
            while (!latch.await(500, TimeUnit.MILLISECONDS)) if (cancel.get()) return false
            onMain { marks.clear() }
            return yes && !cancel.get()
        }

        override fun report(event: AgentEvent) {
            if (event is AgentEvent.Step) doing = event.step.say.ifBlank { AgentLoop.describe(event.step.action, event.frame) }
            onMain { show(event) }
        }

        private fun show(event: AgentEvent) {
            if (cancel.get()) return
            when (event) {
                is AgentEvent.Step -> {
                    val line = doing
                    agentBar.step("${tuc.settings.wakeName.uppercase()} ▸ STEP ${event.n}", line)
                    chat.add(ChatLog.Who.SYSTEM, "${event.n} ▸ $line")
                }
                is AgentEvent.Blocked -> chat.add(ChatLog.Who.SYSTEM, "⛔ ${event.reason}")
                is AgentEvent.Retry -> Unit
            }
        }

        private fun target(a: AgentAction, frame: Frame): Rect? {
            val t = when (a) { is AgentAction.Tap -> a.target; is AgentAction.LongPress -> a.target; is AgentAction.Type -> a.target; else -> null } ?: return null
            RiskPolicy.elementOf(a, frame)?.let { if (t is Target.Element) return it.bounds }
            val p = t.resolve(frame) ?: return null
            return Rect(p.x - 24f, p.y - 24f, 48f, 48f)
        }

        private fun onMain(block: () -> Unit) { scope.launch { block() } }
    }

    // ---- lessons (TutorialOverlay): steps that complete themselves --------------------------

    fun teach(goal: String) {
        job?.cancel()
        chat.add(ChatLog.Who.USER, "Teach me: $goal")
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Making a lesson…")
        chat.close()
        job = scope.launch {
            chat.state = ChatLog.State.THINKING
            try {
                val cap = runCatching { capture(hide = true, live = false) }.getOrElse { fail(reply, "I cannot see the screen: ${it.message}"); return@launch }
                last = cap
                val raw = withContext(Dispatchers.IO) { runCatching { tuc.brain().raw(LessonRunner.prompt(goal), cap.frame) } }
                val runner = raw.mapCatching { LessonRunner(LessonRunner.parse(it)) }.getOrElse { fail(reply, "I could not make the lesson: ${LlmErrors.friendly(it, tuc.settings.brain.model)}"); return@launch }
                lesson = runner
                reply.text = "📘 ${runner.lesson.title}: ${runner.lesson.steps.size} steps. Follow the marks; each step moves on by itself. Type \"next\" to skip a step or \"stop\" to end."
                runner.begin(Images.hash(cap.bitmap))
                showStep(cap)
            } finally {
                chat.state = ChatLog.State.IDLE
            }
        }
    }

    fun nextStep() { lesson?.next(last?.let { Images.hash(it.bitmap) }); refresh(0) }

    private fun showStep(cap: Captured) {
        val r = lesson ?: return
        val step = r.step
        if (step == null) {
            lesson = null; marks.clear()
            chat.add(ChatLog.Who.TUC, "✓ Lesson done! You can do it yourself next time.")
            status("TUC ▸ DONE", "Lesson done! You can do it yourself next time.")
            if (tuc.settings.speak) voice.say("Done. You can do it yourself next time.")
            return
        }
        val head = "STEP ${r.index + 1}/${r.lesson.steps.size}"
        val target = r.target(cap.frame)
        if (target != null) show(listOf(PlacedMark(MarkShape.parse(step.shape) ?: MarkShape.ARROW, target, step.title, Certainty.CONFIRMED)), cap, forever = true)
        else marks.clear()
        val why = if (step.why.isNotBlank()) "\nWhy: ${step.why}" else ""
        val missing = if (target == null) "\n(I cannot see \"${step.target}\" yet. Scroll or go back.)" else ""
        status("TUC ▸ $head", "${step.title}$why$missing")
        chat.add(ChatLog.Who.SYSTEM, "$head ▸ ${step.title}")
        if (tuc.settings.speak) voice.say("${step.title}. ${step.why}")
    }

    private val keyCatcher = KeyCatcher(this)

    /** "Sign in with Google": the arrow on AI Studio's button TUC could not press itself. */
    internal fun pointForSignIn(b: ARect, label: String) {
        showScreen(listOf(PlacedMark(MarkShape.ARROW, Rect(b.left.toFloat(), b.top.toFloat(), b.width().toFloat(), b.height().toFloat()), label, Certainty.CONFIRMED)))
        status("TUC ▸ SIGN IN", label)
    }

    internal fun later(ms: Long, block: () -> Unit) { scope.launch { delay(ms); block() } }

    /** Whatever an app sends here, an error in handling it must not crash TUC: Android would turn it off. */
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        runCatching { onEvent(event) }.onFailure { tuc.recordError(it) }
    }

    private fun onEvent(event: AccessibilityEvent) {
        runCatching { keyCatcher.onEvent(event) }
        if (event.packageName?.toString() != packageName) when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> tappedMark(event)
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> screenMoved = true
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) screenMoved = true // TUC's own screens came up or went
        val runner = lesson ?: return
        val cap = last ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val b = ARect().also { r -> event.source?.getBoundsInScreen(r) }
                if (!b.isEmpty && runner.onTap(b.exactCenterX() * cap.k, b.exactCenterY() * cap.k, cap.frame, Images.hash(cap.bitmap))) refresh(700)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ->
                if (event.packageName?.toString() != packageName) refresh(900)
        }
    }

    /** Look again after the screen settles, at most every 1.5 s; completes "change" and "text" steps. */
    private fun refresh(delayMs: Long) {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            delay(maxOf(delayMs, 1500 - (System.currentTimeMillis() - lastRefresh)))
            lastRefresh = System.currentTimeMillis()
            val cap = runCatching { capture(hide = false, live = true) }.getOrNull() ?: return@launch
            last = cap
            lesson?.onFrame(cap.frame, Images.hash(cap.bitmap))
            showStep(cap)
        }
    }

    // ---- live conversation about the screen (Gemini Live + point_at) -----------------------

    @SuppressLint("MissingPermission")
    fun toggleLive() {
        if (live != null) { stopLive(); chat.add(ChatLog.Who.SYSTEM, "LIVE ▸ OFF"); return }
        val key = tuc.settings.liveKeyOrBrain
        if (key.isBlank()) { chat.add(ChatLog.Who.SYSTEM, "Sign in with Google first (⚙ Settings ▸ 1): Live talks with Gemini."); return }
        ear.pause() // Live needs the microphone
        chat.close()
        val io = AudioIO().also { audio = it }
        val session = GeminiLive(key, tuc.settings.geminiLiveModel, LIVE_SYSTEM, object : GeminiLive.Listener {
            override fun onReady() { scope.launch { status("TUC ▸ LIVE", "Live. Just talk; I point at things on the screen."); chat.add(ChatLog.Who.SYSTEM, "LIVE ▸ ON") } }
            override fun onAudio(pcm: ByteArray) = io.play(pcm)
            override fun onInterrupted() { io.flushPlayback(); scope.launch { liveMsg = null } }
            override fun onTranscript(text: String) {
                scope.launch {
                    val tv = liveMsg ?: chat.add(ChatLog.Who.TUC, "").also { liveMsg = it }
                    tv.append(text)
                    status("TUC ▸ LIVE", tv.text.toString().takeLast(160))
                }
            }
            override fun onPointAt(description: String, shape: String): String { scope.launch { liveMsg = null }; return pointLive(description, shape) }
            override fun onClosed(reason: String) { scope.launch { stopLive(); chat.add(ChatLog.Who.SYSTEM, "LIVE ▸ ENDED: $reason") } }
        })
        live = session
        chat.state = ChatLog.State.LIVE
        chat.setLive(true)
        session.connect()
        io.start { session.sendAudio(it) }
        val pacer = FramePacer()
        liveLoop = scope.launch {
            while (isActive) {
                delay(1000) // screenshots are rate-limited; the pacer then picks 1 fps speaking, 0.3 fps idle
                if (!session.ready) continue
                val cap = runCatching { capture(hide = false, live = true) }.getOrNull() ?: continue
                if (pacer.shouldSend(System.currentTimeMillis(), io.speaking, Images.hash(cap.bitmap))) {
                    last = cap
                    cap.frame.jpeg?.let(session::sendFrame)
                }
            }
        }
    }

    private fun pointLive(description: String, shape: String): String {
        val cap = last ?: return "no picture yet"
        val mark = runCatching { tuc.brain().ground(description, cap.frame, MarkShape.parse(shape) ?: MarkShape.ARROW) }.getOrNull()
            ?: return "could not find it on the screen; describe it in words instead"
        scope.launch { show(listOf(mark.copy(label = mark.label.take(40))), cap) }
        return "arrow shown at ${mark.label}" + if (mark.certainty == Certainty.APPROXIMATE) " (approximate)" else ""
    }

    private fun stopLive() {
        liveLoop?.cancel(); liveLoop = null
        live?.close(); live = null
        audio?.stop(); audio = null
        liveMsg = null
        ear.resume()
        chat.state = ChatLog.State.IDLE
        chat.setLive(false)
    }

    // ---- seeing ------------------------------------------------------------------------------

    /** [tree]: the screen's elements when they were just read, so they are not read twice. [sharp]: small print matters. */
    private suspend fun capture(hide: Boolean, live: Boolean, tree: Pair<List<UiElement>, String>? = null, sharp: Boolean = false): Captured {
        chat.close() // never our own chat in the picture
        afterLeaving()
        if (hide) { root.visibility = View.INVISIBLE; delay(120) }
        val shot = try { ScreenEyes.screenshot(this) } finally { root.visibility = View.VISIBLE }
        return withContext(Dispatchers.Default) {
            val (nodes, pkg) = tree ?: ScreenEyes.elements(this@TucAccessibilityService)
            val (fw, fh) = ImageBudget.sizeFor(tuc.settings.brain.kind, shot.width, shot.height, live, sharp)
            val k = fw / shot.width.toFloat()
            val small = Images.scaled(shot, fw, fh)
            val scaled = nodes.map { it.copy(bounds = it.bounds.scale(k)) }
            // Apps that draw their own UI (games, Flutter, web canvases) expose few labels: read the pixels,
            // all of them: in the smaller picture the AI gets, small print is gone.
            val jpeg = async { Images.jpeg(small, if (live) 60 else 72) }
            val ocr = if (live && scaled.size > 8) emptyList() else runCatching { eyes.read(shot, 1000).map { it.copy(bounds = it.bounds.scale(k)) } }.getOrDefault(emptyList())
            val frame = Frame(FrameSource.SCREEN, fw, fh, jpeg.await(), scaled + ocr, pkg)
            Captured(frame, k, small)
        }
    }

    private fun show(list: List<PlacedMark>, cap: Captured, forever: Boolean = false) = show(list, cap.k, forever)

    /** Marks already in screen pixels. */
    private fun showScreen(list: List<PlacedMark>) = show(list, 1f)

    private fun show(list: List<PlacedMark>, k: Float, forever: Boolean = false) {
        marks.lifetimeMs = if (forever) Settings.MARK_LIMIT_MS else tuc.settings.markMs
        shownK = k
        marks.show(list, mappingFor(k))
        follow(k)
    }

    /** Frame pixels (k per screen pixel) to the overlay's own pixels. */
    private fun mappingFor(k: Float): MarkView.Mapping {
        val loc = IntArray(2).also { root.getLocationOnScreen(it) }
        return MarkView.Mapping(1f / k, -loc[0].toFloat(), -loc[1].toFloat())
    }

    // ---- following: bigarrow's Follower and ClickWatcher -------------------------------------------

    /**
     * Keeps every mark on its thing while the page scrolls or moves: a mark on a named control is
     * found again by that name, one on pixels moves with the named things round it. While the target
     * is scrolled away, another app is in front or the chat is open, the marks are put away and come
     * back with it; they go for good only after [GONE_MS] out of sight.
     */
    private fun follow(k: Float) {
        followJob?.cancel()
        var shown = marks.current
        if (shown.isEmpty() || marks.touring) return
        followJob = scope.launch {
            var then = treeNow() ?: return@launch
            val home = frontApp()
            val since = android.os.SystemClock.uptimeMillis()
            var anchors = shown.map { Follow.anchor(it.rect.scaledBy(1f / k), then) }
            val blind = anchors.all { it == null } && Follow.blind(then) // a game, a picture: nothing to hold on to
            var lostAt = 0L
            screenMoved = false
            while (isActive && marks.current === shown) {
                delay(if (marks.hidden) FOLLOW_MS * 2 else FOLLOW_MS)
                val t = android.os.SystemClock.uptimeMillis()
                if (blind && t - since > BLIND_MS) { marks.clear(); break }
                val away = chat.isOpen
                if (!away && !screenMoved && lostAt == 0L) continue
                screenMoved = false
                val now = if (!away && frontApp() == home) treeNow() else null
                if (marks.current !== shown) break
                val moves = shown.indices.map { i ->
                    if (now == null) null else if (blind) 0f to 0f
                    else anchors[i]?.let { a -> Follow.find(a, now)?.let { Follow.shift(a.rect, it) } } ?: if (anchors[i] == null) Follow.near(shown[i].rect.scaledBy(1f / k), then, now) else null
                }
                val common = Follow.median(moves.filterNotNull())
                if (common == null) {
                    if (lostAt == 0L) lostAt = t
                    if (now == null || t - lostAt > LOST_MS) marks.hidden = true
                    if (t - lostAt > GONE_MS) { marks.clear(); break }
                    continue
                }
                lostAt = 0L
                marks.hidden = false
                val each = moves.map { it ?: common }
                then = now!!
                if (each.all { it.first == 0f && it.second == 0f }) continue
                anchors = anchors.mapIndexed { i, a -> a?.copy(rect = a.rect.moved(each[i])) }
                marks.update(shown.mapIndexed { i, m -> m.copy(rect = m.rect.moved(each[i], k), to = m.to?.moved(each[i], k)) }, mappingFor(k))
                shown = marks.current
                placeClear()
            }
        }
    }

    private suspend fun frontApp(): String = withContext(Dispatchers.Default) { runCatching { ScreenEyes.frontApp(this@TucAccessibilityService) }.getOrDefault("") }

    // ---- "clear": the one thing on the arrows' screen that can be touched ----------------------------

    private var clearChip: View? = null
    private val clearPlace by lazy {
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
        ).apply { x = dp(14) }
    }

    /** Arrows stay until their target is tapped, so there is a small button to send them away as well. */
    private fun arrowsVisible(visible: Boolean) {
        val want = visible && agentCancel == null && lesson == null
        val chip = clearChip
        if (want && chip == null) {
            val c = HudKit.chip(this, if (marks.current.size > 1) "Clear arrows" else "Clear arrow", Glyph.CROSS, Hud.AMBER) { marks.clear() }
                .apply { background = Hud.PanelDrawable(this@TucAccessibilityService, accent = Hud.AMBER, deep = true) }
            setClearPlace()
            if (runCatching { wm.addView(c, clearPlace) }.isSuccess) clearChip = c
        } else if (!want && chip != null) { clearChip = null; runCatching { wm.removeView(chip) } }
    }

    private fun placeClear() { clearChip?.let { setClearPlace(); runCatching { wm.updateViewLayout(it, clearPlace) } } }

    /** Above the caption, on the side (or at the end of the screen) where it covers no target. */
    private fun setClearPlace() {
        val m = resources.displayMetrics
        val w = dp(150).toFloat(); val h = dp(44).toFloat(); val x = dp(14).toFloat()
        val low = dp(94) + if (caption.visibility == View.VISIBLE) caption.height else 0
        val targets = marks.current.map { it.rect.scaledBy(1f / shownK) }
        val spots = listOf(Gravity.BOTTOM or Gravity.END, Gravity.BOTTOM or Gravity.START, Gravity.TOP or Gravity.END, Gravity.TOP or Gravity.START)
        val g = spots.firstOrNull { s ->
            val left = if (s and Gravity.END == Gravity.END) m.widthPixels - x - w else x
            val top = if (s and Gravity.BOTTOM == Gravity.BOTTOM) m.heightPixels - low - h else dp(60).toFloat()
            targets.none { it.intersect(Rect(left - 8f, top - 8f, w + 16f, h + 16f)) != null }
        } ?: spots[0]
        clearPlace.gravity = g
        clearPlace.y = if (g and Gravity.BOTTOM == Gravity.BOTTOM) low else dp(60)
    }

    private suspend fun treeNow(): List<UiElement>? = treeWithApp()?.first

    /** The screen's named elements and the app in front, read off the main thread (a long page takes a while). */
    private suspend fun treeWithApp(): Pair<List<UiElement>, String>? =
        withContext(Dispatchers.Default) { runCatching { ScreenEyes.elements(this@TucAccessibilityService) }.getOrNull() }

    /** The human tapped what TUC pointed at: a check flashes and the marks go (the arrow did its job). */
    private fun tappedMark(event: AccessibilityEvent) {
        if (!::marks.isInitialized || marks.touring || marks.hidden) return
        val shown = marks.current.ifEmpty { return }
        val b = ARect().also { r -> event.source?.getBoundsInScreen(r) }
        if (b.isEmpty) return
        val tap = Rect(b.left.toFloat(), b.top.toFloat(), b.width().toFloat(), b.height().toFloat())
        val i = Follow.tapped(tap, shown.map { it.rect.scaledBy(1f / shownK) }, resources.displayMetrics.let { Rect(0f, 0f, it.widthPixels.toFloat(), it.heightPixels.toFloat()) })
        if (i >= 0) marks.confirmTap(i)
    }

    private fun Rect.moved(d: Pair<Float, Float>, k: Float = 1f) = Rect(x + d.first * k, y + d.second * k, w, h)

    /** The HUD caption at the bottom of the screen: a readout line and the message. */
    internal fun status(head: String, s: String) {
        if (chat.isOpen) { chat.setStatus(head); return }
        caption.text = "$head\n$s"
        caption.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
        caption.removeCallbacks(hideCaption)
        caption.postDelayed(hideCaption, (6_000L + s.length * 60L).coerceAtMost(30_000L)) // time enough to read it
        caption.post { placeClear() }
    }

    private val hideCaption = Runnable { if (lesson == null && live == null) { caption.visibility = View.GONE; placeClear() } }

    private fun addOverlay() {
        root = FrameLayout(this)
        marks = MarkView(this)
        marks.onVisible = ::arrowsVisible
        root.addView(marks, FrameLayout.LayoutParams(-1, -1))
        caption = Hud.label(com.tuc6.app.overlay.HudTextView(this), sizeSp = 14f).apply {
            background = Hud.PanelDrawable(this@TucAccessibilityService)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            maxLines = 5
            visibility = View.GONE
        }
        root.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(14), 0, dp(14), dp(88)) })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
        wm.addView(root, lp)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun Rect.scale(k: Float) = Rect(x * k, y * k, w * k, h * k)
    private fun Rect.scaledBy(k: Float) = scale(k)

    companion object {
        @Volatile var instance: TucAccessibilityService? = null
            private set

        /** What TUC says when only its name is called. */
        private val REPLIES = listOf("Yes?", "Yes, sir?", "Go ahead.")

        private val SKIP = setOf("next", "susunod", "laktaw", "skip", "sunod")
        private val STOP = setOf("stop", "tigil", "itigil", "cancel", "tama na")
        private val TEACH_PREFIX = Regex("^(turuan mo ako|turuan mo ko|turuan ako|teach me|ituro mo sa akin kung paano|ituro mo kung paano|ipakita mo kung paano|show me how)\\s*(kung paano |paano |how to |to |mag-?)?", RegexOption.IGNORE_CASE)
        /** How long the chat screen takes to step aside for the app behind it. */
        private const val LEAVE_MS = 650L

        /** How often the follower may look again while the screen moves, and how long a gone target is waited for. */
        private const val FOLLOW_MS = 250L
        private const val LOST_MS = 1800L
        private const val GONE_MS = 30_000L
        /** On a page without names nothing tells that it changed: arrows there go after a minute. */
        private const val BLIND_MS = 60_000L

        /** This many letters in the app's own labels are a text to read; with fewer, the picture is read too. */
        private const val ENOUGH_LETTERS = 120
        /** How much of a text that was read aloud is kept in the chat. */
        private const val CHAT_TEXT = 6_000
        private const val MAX_PAGES = 80

        private const val LIVE_SYSTEM = "You are TUC, a friendly guide who can see the user's phone screen and point at things on it. " +
            "Speak briefly, like a friend beside them, in English unless they ask for another language. " +
            "Whenever you tell them where something is, call point_at with a clear description of it so an arrow appears on their screen. " +
            "You never tap for them; you show where and explain why."
    }
}

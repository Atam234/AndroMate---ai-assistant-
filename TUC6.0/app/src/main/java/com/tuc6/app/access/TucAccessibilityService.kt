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
import com.tuc6.core.talk.TalkIntent
import com.tuc6.core.talk.Window
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.tour.Tour
import com.tuc6.core.tour.TourIntent
import com.tuc6.app.read.Reader
import com.tuc6.app.voice.Voice
import com.tuc6.app.wake.WakeEar
import com.tuc6.core.agent.AgentAction
import com.tuc6.core.agent.AgentEvent
import com.tuc6.core.agent.AgentLoop
import com.tuc6.core.agent.AgentPhone
import com.tuc6.core.agent.AgentResult
import com.tuc6.core.agent.AgentStep
import com.tuc6.core.agent.ArrowIntent
import com.tuc6.app.voice.Names
import com.tuc6.core.agent.Halt
import com.tuc6.core.agent.Mind
import com.tuc6.core.web.LookUp
import com.tuc6.core.agent.Motion
import com.tuc6.core.agent.Now
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Teach
import com.tuc6.core.web.Address
import com.tuc6.core.web.Plan
import com.tuc6.core.web.Rich
import com.tuc6.core.agent.YesNo
import com.tuc6.core.hear.Sound
import com.tuc6.core.agent.RiskPolicy
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.Target
import com.tuc6.core.agent.Settle
import com.tuc6.core.agent.Wake
import com.tuc6.core.hear.Hearing
import com.tuc6.core.lesson.Guide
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
import kotlinx.coroutines.withTimeoutOrNull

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
    internal lateinit var marks: MarkView
        private set
    private lateinit var caption: TextView
    private val chat: ChatLog get() = tuc.chat
    private lateinit var voice: Voice
    private val eyes by lazy { OnDeviceEyes() }
    private var job: Job? = null
    private var last: Captured? = null
    /** Every answer's marks, so tapping it in the chat points again. */
    private val answers = mutableListOf<Pair<List<PlacedMark>, Float>>()
    /** The last question asked about the screen, for "look closer". */
    private var lastQuestion: String? = null
    /** Leads someone through a website or an app just now. */
    private var guide: GuideRun? = null
    private var followJob: Job? = null
    /** Set by scroll and content events: the follower looks again only when the screen moved. */
    @Volatile private var screenMoved = false
    /** The scale of the marks now on screen (frame pixels per screen pixel). */
    private var shownK = 1f
    private var live: ScreenLive? = null
    internal lateinit var agentBar: AgentBar
        private set
    private val hands by lazy { PhoneHands(this) }
    private val quickHands by lazy { com.tuc6.app.agent.QuickHands(this) { this } }
    @Volatile private var agentCancel: AtomicBoolean? = null
    /** The order the agent works on. */
    private var agentGoal = ""
    /** "⟳ Working…" in the chat: what became of it goes there. */
    private var workMsg: ChatLog.Msg? = null
    private val scroller get() = tuc.scroller
    private var lastMotion: Motion? = null
    private var motionAt = 0L
    /** The scroll going on, or the one just done: "pa", "pataas naman", "sobra" are about it. */
    internal val motionNow: Motion? get() = scroller.motion ?: lastMotion?.takeIf { android.os.SystemClock.elapsedRealtime() - motionAt < FRESH_MS }
    /** An order the agent paused on to ask the user something; the next chat message answers it. */
    internal var pendingGoal: String? = null

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WindowManager::class.java)
        voice = Voice(this)
        addOverlay()
        agentBar = AgentBar(this, wm, onRead = { c -> guide?.let { it.word(when (c) { ReadIntent.Command.NEXT -> Teach.Word.NEXT; ReadIntent.Command.PAUSE -> Teach.Word.PAUSE; ReadIntent.Command.GO_ON -> Teach.Word.GO_ON; else -> Teach.Word.AGAIN }) } ?: reader.command(c) }, onTouchElsewhere = { scroller.touched() }, onStop = ::stopAgent)
        status("TUC ▸ ONLINE", "Open TUC6.0 to chat, or say \"${tuc.settings.wakeName}\".")
        ear = WakeEar(this, object : WakeEar.Callbacks {
            override fun onSpotted() = onWakeHeard()
            override fun onLost() = onWakeLost()
            override fun onHeard(command: String) = onWake(command)
            // Not while TUC itself speaks: it would hear its own "stop".
            override fun stoppable() = (agentCancel != null || scroller.motion != null) && !agentBar.asking && !voice.speaking
            override fun onStop() { if (doing().isNotBlank()) halted("stop", spoken = true) }
        })
        tuc.settings.watch(prefWatcher)
        tuc.jarvis.applyWake() // the app's own ear lets go of the microphone; this one takes over
        applyWakeSettings()
        tuc.head.refresh()
    }

    override fun onDestroy() {
        // Turning the service off and on can destroy the old copy after the new one connected:
        // only forget it if it is still this one, or the app and the wake word lose TUC.
        if (instance === this) instance = null
        tuc.head.refresh() // the chat head floats by another right now, or goes
        stopLive()
        if (::ear.isInitialized) ear.release()
        if (instance == null) tuc.jarvis.applyWake() // Jarvis keeps hearing you without Accessibility
        tuc.settings.unwatch(prefWatcher)
        agentCancel?.set(true)
        scroller.stop()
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

    /** Typed (or said) in the chat. On the chat screen questions are answered in words unless pointing is asked for; in the panel they may well be about the app behind it. */
    fun fromApp(text: String, spoken: Boolean = false) = route(text, spoken, inApp = chat.inApp)

    /**
     * What to do with an order or a question. First what the phone understands by itself, at once: a
     * stop, a yes or no, a scroll, the flashlight... What is left goes to [think].
     */
    private fun route(text: String, spoken: Boolean, inApp: Boolean = false) {
        val said = Wake.command(text, tuc.settings.wakeName)?.takeIf { it.isNotBlank() } ?: text
        if (tuc.jarvis.chose(said, spoken)) return
        if (questionOpen) YesNo.of(said)?.let { chat.add(ChatLog.Who.USER, said); answerOpen(it); return }
        // "Sandali lang" to someone who leads you is a pause, "tapos na" is the next step: neither ends it.
        val halt = if (guide != null && Teach.word(said) != null) null else Halt.parse(said) ?: Halt().takeIf { doing().isNotBlank() && Halt.meant(said) }
        if (halt != null) {
            // "Stop scroll pababa" while it goes down is one stop, not a stop and a new scroll.
            val again = (QuickCommand.parse(halt.then) as? QuickCommand.Scroll)?.motion?.direction?.let { it == scroller.motion?.direction } ?: false
            if (halt.then.isBlank() || again) { halted(said, spoken); return }
            stopAll(); route(halt.then, spoken, inApp); return
        }
        if (tuc.jarvis.readerTook(said)) return
        if (reader.running) {
            ReadIntent.command(said)?.let { chat.add(ChatLog.Who.USER, said); reader.command(it); return }
            // "Jarvis, lakasan ang volume" in the middle of it: done, and the reading goes on. Anything bigger ends it.
            if (QuickCommand.parse(said, motionNow).let { it == null || !aside(it) }) reader.stop()
        }
        com.tuc6.core.memory.MemoryIntent.parse(said)?.let { chat.add(ChatLog.Who.USER, said); tuc.jarvis.memo(it, aloud(spoken)); showAnswer(); return }
        if (TalkIntent.parse(said)?.let { tuc.jarvis.chats(it, said, aloud(spoken)) } == true) return
        // "Hanapin mo ang pinag-usapan natin": that stands in the chats, on no website and no screen.
        val back = TalkIntent.asksBack(said)
        if (ArrowIntent.clears(said) && marks.current.isNotEmpty()) { chat.add(ChatLog.Who.USER, said); marks.clear(); chat.add(ChatLog.Who.TUC, "Arrows cleared."); return }
        ReadIntent.parse(said)?.let { if (it.what == ReadIntent.What.ANSWER) tuc.jarvis.readAnswer(said) else readScreen(said, it.whole); return }
        if (player.running) TourIntent.command(said)?.let { chat.add(ChatLog.Who.USER, said); player.command(it); return }
        // "Isa-isahin mo ang nasa screen": point at everything, one by one (never an order for the agent).
        if (TourIntent.asksForTour(said)) { screenTour(said, spoken); return }
        // "Tapos na", "hindi ko makita", "ano ang ilalagay ko rito?" on the way: for whoever leads them. Orders are still orders.
        guide?.let { g ->
            val order = Teach.word(said) == null && (QuickCommand.parse(said, motionNow) != null || LookUp.of(said) != null || Router.wants(said) == Router.Mode.DO || Teach.of(said)?.let { !it.here || it.goal.isNotBlank() } == true)
            if (g.took(said, question = !order)) { chat.close(); return }
        }
        if (com.tuc6.core.agent.TucBrain.wantsCloserLook(said)) lastQuestion?.let { ask(it, spoken, closer = true); return }
        val pending = pendingGoal
        if (pending == null && !back) Teach.of(said)?.let { teach(it, said, spoken); return }
        if (pending == null && !back) LookUp.of(said)?.let { chat.add(ChatLog.Who.USER, said); findOut(said, it, spoken); return }
        // Scroll, flashlight, volume, alarm, "tawagan si Mama", "buksan ang YouTube": done at once, no AI.
        QuickCommand.parse(said, motionNow)?.let { if (pending == null || aside(it) || it is QuickCommand.Scroll || it is QuickCommand.Global) { quick(it, said, spoken); return } }
        val mode = if (back) Router.Mode.CHAT else if (inApp) Router.inApp(said, ::onPhone) else Router.route(said)
        // What can only be about the screen goes straight to looking; everything else is thought about once.
        val looks = mode == Router.Mode.POINT && (inApp || Router.looks(said))
        if (tuc.settings.brainReady && !looks) think(said, spoken, mode)
        else follow(said, spoken, mode)
    }

    /** What the words alone suggest, when nobody could be asked what they mean. [added]: they are in the chat already. */
    private fun follow(said: String, spoken: Boolean, mode: Router.Mode, added: Boolean = false) {
        val pending = pendingGoal
        when {
            pending != null && mode == Router.Mode.DO -> runAgent(pending, spoken, answer = said, addUser = !added)
            mode == Router.Mode.DO -> runAgent(said, spoken, addUser = !added)
            mode == Router.Mode.CHAT -> tuc.jarvis.chat(said, spoken, addUser = !added)
            else -> ask(said, spoken, addUser = !added)
        }
    }

    /**
     * One question to the AI, with what is going on and what was said before ([Mind]). It either
     * answers, and the words come as they are written, or says what is to be done, which is done.
     */
    private fun think(said: String, spoken: Boolean, mode: Router.Mode) {
        val now = now()
        val working = agentCancel != null || scroller.motion != null
        chat.add(ChatLog.Who.USER, said)
        if (!working) { job?.cancel(); status("${tuc.settings.wakeName.uppercase()} ▸ THINKING", said) }
        val mine = tuc.jarvis.think(said, now, spoken) { wish ->
            rest()
            when (wish) {
                null -> follow(said, spoken, mode, added = true)
                is Mind.Wish.Do -> { pendingGoal = null; quick(wish.orders, said, spoken, addUser = false, words = wish.words) }
                is Mind.Wish.Work -> runAgent(wish.goal, spoken, addUser = false)
                is Mind.Wish.Which -> tuc.jarvis.which(wish, spoken)
                is Mind.Wish.Memo -> tuc.jarvis.memo(wish.what, aloud(spoken))
                is Mind.Wish.Show -> ask("show me ${wish.thing}", spoken, addUser = false)
                is Mind.Wish.See -> ask(said, spoken, addUser = false)
                is Mind.Wish.Read -> readScreen(said, wish.whole, addUser = false)
                is Mind.Wish.Talk -> tuc.jarvis.chat(said, spoken, addUser = false)
                is Mind.Wish.Find -> findOut(said, wish.what, spoken)
                is Mind.Wish.Learn -> learn(said, wish.what, spoken)
                is Mind.Wish.Lead -> lead(tuc.jarvis.lastPlan?.takeIf { chat.inApp || wish.goal.isBlank() } ?: Plan(wish.goal), spoken)
                is Mind.Wish.Ask -> { chat.add(ChatLog.Who.TUC, wish.question); if (aloud(spoken)) voice.say(wish.question) }
                Mind.Wish.Stop -> halted(said, spoken, addUser = false)
            }
        }
        if (!working) job = mine
        // Whatever was held while the name was called goes on; and in another app the answer shows on the strip.
        mine.invokeOnCompletion { scope.launch { reader.unhold(); scroller.unhold(); showAnswer() } }
    }

    private fun findOut(said: String, what: LookUp, spoken: Boolean) {
        job?.cancel()
        status("${tuc.settings.wakeName.uppercase()} ▸ SEARCHING THE WEB", what.query)
        job = tuc.jarvis.lookUp(said, what, spoken, addUser = false).also { it.invokeOnCompletion { scope.launch { rest(); showAnswer() } } }
    }

    /** Asked from another app: what was answered is read there, not only in the chat. */
    private fun showAnswer() {
        if (chat.isOpen || agentCancel != null) return
        chat.messages.lastOrNull()?.takeIf { it.who == ChatLog.Who.TUC && it.question == null && !it.text.startsWith("⟳") && !it.text.startsWith("⚡") }
            ?.let {
                status("${tuc.settings.wakeName.uppercase()} ▸ ANSWER", it.plain.take(600))
                // A lesson is in its pictures, and those are in the chat.
                if (it.extras.lesson && it.extras.plan == null && Rich.parts(it.text, it.extras.pics.size, lesson = true).count { p -> p is Rich.Part.Shown } > 1) chat.open()
            }
    }

    /** What is going on, for understanding few words. */
    internal fun now() = Now(
        doing(), ScreenEyes.frontApp(this).takeIf { it != packageName }.orEmpty(),
        asked = pendingGoal?.let { g -> "$g → ${chat.messages.lastOrNull { it.who == ChatLog.Who.TUC && it.text.startsWith("?") }?.text?.removePrefix("?")?.trim().orEmpty().substringBefore("\n")}" }.orEmpty(),
    )

    // ---- what is going on, and ending it -------------------------------------------------------------

    /** What TUC is doing now, in words ("scrolling down"); "" for nothing. Also told to whoever has to understand the next words. */
    internal fun doing(): String = when {
        scroller.motion != null -> scroller.motion!!.doing()
        agentCancel != null -> "carrying out the order \"${agentGoal.take(120)}\""
        ::voice.isInitialized && reader.running || tuc.jarvis.talking -> "reading aloud"
        ::voice.isInitialized && player.running -> "pointing at things one by one"
        guide != null -> "guiding you"
        job?.isActive == true -> "working on what was asked"
        tuc.jarvis.illustrates -> "getting the pictures ready"
        else -> ""
    }

    /** This does not touch what is on the screen, so whatever TUC is doing there goes on. */
    private fun aside(c: QuickCommand) = when (c) {
        is QuickCommand.Torch, is QuickCommand.Volume, is QuickCommand.Media, is QuickCommand.Brightness, is QuickCommand.Switch, QuickCommand.Battery,
        QuickCommand.Time, QuickCommand.Date, is QuickCommand.Notifications -> true
        is QuickCommand.Mine -> c.part == com.tuc6.core.agent.Own.HEAD
        else -> false
    }

    /**
     * Ends everything TUC is doing on the screen or saying, at once and whatever it is. Returns what
     * that was, or "" when there was nothing: only then may anyone say it has stopped.
     */
    internal fun stopAll(): String {
        val was = doing()
        lastMotion = scroller.stop()?.also { motionAt = android.os.SystemClock.elapsedRealtime() } ?: lastMotion
        job?.cancel(); job = null
        pendingGoal = null
        hush()
        tuc.jarvis.quiet()
        reader.stop()
        player.stop()
        val led = guide != null
        guide?.stop(); guide = null
        val c = agentCancel
        agentCancel = null
        c?.set(true)
        workMsg?.let { if (it.text.startsWith("⟳")) it.text = "Stopped." }
        workMsg = null
        agentBar.dismiss() // an open question is a no
        if (live != null) live?.bar()
        marks.stopScan()
        if (c != null || led) marks.clear()
        rest()
        if (c != null) chat.add(ChatLog.Who.SYSTEM, "AGENT ▸ STOPPED BY YOU")
        if (was.isNotBlank()) live?.orderEnded("The user stopped it.")
        return was
    }

    /** The state to show while nothing new happens. */
    private fun rest() {
        chat.state = when {
            live != null -> ChatLog.State.LIVE
            agentCancel != null || scroller.motion != null || guide != null -> ChatLog.State.ACTING
            else -> ChatLog.State.IDLE
        }
    }

    /** "Stop": ends it, waits until it really is over, and only then says so. */
    private fun halted(said: String, spoken: Boolean, addUser: Boolean = true) {
        if (addUser) chat.add(ChatLog.Who.USER, said)
        val was = stopAll()
        tuc.jarvis.stopPictures()
        scope.launch {
            withTimeoutOrNull(3000) { while (scroller.moving) delay(30) }
            if (was.isBlank()) withContext(Dispatchers.IO) { runCatching { quickHands.run(QuickCommand.Media(QuickCommand.MediaKey.PAUSE)) } }
            val text = if (was.isBlank()) "I was not doing anything. Music is paused, if any was playing." else "Stopped $was."
            chat.add(ChatLog.Who.TUC, text)
            status("${tuc.settings.wakeName.uppercase()} ▸ STOPPED", text)
            if (aloud(spoken)) voice.say(if (was.isBlank()) "Nothing is running." else "Stopped.")
        }
    }

    /** A yes-or-no question is waiting, on the strip or in the chat. */
    private val questionOpen: Boolean get() = agentBar.asking || chat.messages.lastOrNull { it.who == ChatLog.Who.TUC }?.question != null
    internal fun answerOpen(yes: Boolean): Boolean {
        if (agentBar.asking) { agentBar.answer(yes); return true }
        val m = chat.messages.lastOrNull { it.who == ChatLog.Who.TUC && it.question != null } ?: return false
        chat.answer(m, yes)
        return true
    }

    /** Something new begins on the screen: whatever went on there is over, without a word about it. */
    private fun clearTheWay(led: Boolean = false) {
        // "Lakasan ang volume", "bumalik" on the way: done, and they are led on.
        if (!led) guide?.let { it.stop(); guide = null; agentBar.dismiss(); marks.clear() }
        lastMotion = scroller.stop()?.also { motionAt = android.os.SystemClock.elapsedRealtime() } ?: lastMotion
        job?.cancel()
        agentCancel?.let { it.set(true); agentCancel = null; agentBar.dismiss(); marks.clear() }
        workMsg?.let { if (it.text.startsWith("⟳")) it.text = "Stopped for a new order." }
        workMsg = null
    }

    /** "Saan ang X" typed in the app points only when X is on this phone (an app or a setting). */
    private fun onPhone(subject: String) = com.tuc6.app.agent.Apps.find(this, subject) != null ||
        Regex("\\b(wi-?fi|bluetooth|data|hotspot|airplane|display|sound|battery|storage|location|notification|settings?|dark mode|nfc|brightness|volume)\\b").containsMatchIn(subject.lowercase())

    /** Waits for the chat to finish stepping aside, so TUC sees the app behind it. */
    private suspend fun afterLeaving() {
        val since = android.os.SystemClock.uptimeMillis() - chat.leftAt
        if (since in 0 until chat.leavesIn) delay(chat.leavesIn - since)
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
    fun ask(question: String, spoken: Boolean = false, closer: Boolean = false, addUser: Boolean = true) {
        clearTheWay()
        marks.clear() // the arrows of the last question
        lastQuestion = question
        val soFar = chat.soFar()
        if (addUser) chat.add(ChatLog.Who.USER, question)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Looking at the screen…").also { workMsg = it }
        val fromPanel = chat.isOpen && !chat.inApp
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
                        val ans = brain.ask(question, cap.frame, soFar.past(question, Window.LOOK))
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
                    // Several marks are numbered on the screen: the chat says which number is which.
                    val legend = com.tuc6.core.snap.Mentions.legend(a.marks)
                    val more = if (a.marks.size >= 3) "\n(Say \"one by one\" and I point at each in turn.)" else ""
                    reply.text = if (a.marks.isNotEmpty()) "$text${if (legend.isNotEmpty()) "\n\n$legend$more" else ""}\n\n↗ tap to point again" else text
                    if (a.marks.isNotEmpty()) { answers += a.marks to cap.k; chat.setReplay(reply, answers.lastIndex) }
                    else if (fromPanel) tuc.head.expand() // asked in the panel, and nothing to point at: read there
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
    fun readScreen(said: String, whole: Boolean, addUser: Boolean = true) {
        clearTheWay()
        player.stop(silent = true); reader.stop(silent = true); marks.clear()
        if (addUser) chat.add(ChatLog.Who.USER, said)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Reading the screen…").also { workMsg = it }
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
    internal suspend fun readPage(): List<PageText.Part> {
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
        clearTheWay()
        player.stop(silent = true)
        chat.add(ChatLog.Who.USER, question)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Going through the screen…").also { workMsg = it }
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
        return tuc.answerLanguage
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
    fun askByVoice(inApp: Boolean = chat.inApp) {
        status("TUC ▸ LISTENING", "Speak after the chime…")
        tuc.jarvis.hear(
            voice, ear,
            onPartial = { status(if (chat.whisper) "TUC ▸ LISTENING ▸ WHISPER" else "TUC ▸ LISTENING", "… $it") },
            // Nothing said after the name (or it woke by mistake): no alarm, just say so quietly.
            onNothing = { status("TUC ▸ READY", "$it Call again: \"${tuc.settings.wakeName}\"."); reader.unhold(); scroller.unhold(); tuc.jarvis.unhold(); rest() },
        ) { tuc.heard(it); route(it, spoken = true, inApp = inApp) }
    }

    /** Starts, stops or restarts the ear to match the settings (also called when they change). */
    fun applyWakeSettings() {
        if (::ear.isInitialized) ear.follow(tuc.settings, listen = tuc.settings.wakeOn)
    }

    /** The name was caught mid-sentence: light up at once, while the rest of the sentence is heard. */
    fun onWakeHeard() {
        scroller.hold()
        if (agentCancel == null) chat.state = ChatLog.State.LISTENING
        status("${tuc.settings.wakeName.uppercase()} ▸ LISTENING", "…")
    }

    /** It was not the name after all. */
    fun onWakeLost() { scroller.unhold(); if (chat.state == ChatLog.State.LISTENING && agentCancel == null) chat.state = ChatLog.State.IDLE }

    /** The wake word was heard. [command] is what followed it; blank means "listen for it now". */
    fun onWake(command: String) {
        reader.hold(); scroller.hold(); tuc.jarvis.hold() // called while TUC talks, reads or scrolls: hold still and listen
        if (command.isNotBlank()) { ear.resume(); tuc.heard(command); route(Hearing.repair(command, Names.now()), spoken = true); return }
        if (agentCancel != null && !questionOpen) { halted("", spoken = true, addUser = false); ear.resume(); return } // the name alone while working = stop
        if (voice.speaking) voice.hush()
        chat.state = ChatLog.State.LISTENING
        status("${tuc.settings.wakeName.uppercase()} ▸ LISTENING", "Yes? What can I do?")
        if (tuc.settings.wakeSayReply) { voice.say(REPLIES.random()) { askByVoice() }; return }
        askByVoice() // chimes the moment the microphone is open
    }

    // ---- quick commands: done at once, no screenshot, no AI --------------------------------------

    internal fun quick(cmd: QuickCommand, said: String, spoken: Boolean, addUser: Boolean = true) = quick(listOf(cmd), said, spoken, addUser, listOf(said))

    /** One order or several, one after the other. [words]: each of them in plain words. */
    internal fun quick(cmds: List<QuickCommand>, said: String, spoken: Boolean, addUser: Boolean = true, words: List<String> = emptyList()) {
        if (cmds.singleOrNull() == QuickCommand.Stop) { halted(said, spoken, addUser); return }
        if (addUser) chat.add(ChatLog.Who.USER, said)
        val only = cmds.singleOrNull()
        if (only != null && live == null && tuc.jarvis.unclear(only, spoken)) return
        if (only is QuickCommand.Scroll && turned(only.motion, spoken)) return
        val meanwhile = cmds.all(::aside) && doing().isNotBlank()
        if (!meanwhile) clearTheWay(led = true)
        // Home, back, a scroll, a screenshot... act on the app behind the chat, not on the chat itself.
        if (cmds.any { it is QuickCommand.Global || it is QuickCommand.Scroll }) chat.close()
        val name = tuc.settings.wakeName.uppercase()
        val work: suspend CoroutineScope.() -> Unit = {
            if (!meanwhile) { chat.state = ChatLog.State.THINKING; afterLeaving() }
            val told = mutableListOf<String>()
            val aloud = mutableListOf<String>()
            var agent = ""
            var ask: com.tuc6.app.agent.QuickHands.Outcome.Confirm? = null
            for ((i, cmd) in cmds.withIndex()) {
                if (cmd is QuickCommand.Scroll) {
                    val say = scrolling(cmd.motion)
                    told += say.ifBlank { "Scrolled ${cmd.motion.direction.name.lowercase()}." }; aloud += say
                    continue
                }
                val shot = cmd is QuickCommand.Global && cmd.action == QuickCommand.GlobalAction.SCREENSHOT
                if (shot) { root.visibility = View.INVISIBLE; tuc.head.away(true); delay(250) } // not in the picture
                val out = withContext(Dispatchers.IO) {
                    runCatching { quickHands.run(cmd) }.getOrElse { com.tuc6.app.agent.QuickHands.Outcome.Done("I could not do it: ${it.message}") }
                }
                if (shot) { delay(700); root.visibility = View.VISIBLE; tuc.head.away(false) }
                when (out) {
                    is com.tuc6.app.agent.QuickHands.Outcome.Done -> { told += out.say; aloud += out.say }
                    is com.tuc6.app.agent.QuickHands.Outcome.Agent -> agent = listOf(agent, words.getOrNull(i) ?: said).filter { it.isNotBlank() }.joinToString(", then ")
                    is com.tuc6.app.agent.QuickHands.Outcome.Confirm -> ask = out
                }
                // What it opened must be there before the next thing is done to it.
                if (i < cmds.lastIndex && !aside(cmd)) delay(1200)
            }
            if (!meanwhile) rest()
            if (told.isNotEmpty()) quickDone(name, told.joinToString(" "), spoken, aloud.filter { it.isNotBlank() }.joinToString(" "))
            ask?.let { q ->
                if (spoken) voice.say(q.question)
                confirm(q.question) { yes ->
                    if (!yes) { quickDone(name, "OK, I did not do it.", spoken); return@confirm }
                    scope.launch { quickDone(name, withContext(Dispatchers.IO) { runCatching { q.go() }.getOrElse { "I could not do it: ${it.message}" } }, spoken) }
                }
            }
            if (agent.isNotBlank()) runAgent(agent, spoken, addUser = false)
        }
        if (meanwhile) scope.launch(block = work) else job = scope.launch(block = work)
    }

    /** "Pataas naman", "bilisan" while it scrolls by itself: it turns round, or goes faster, and goes on. */
    private fun turned(m: Motion, spoken: Boolean): Boolean {
        val now = scroller.motion ?: return false
        if (now.far != Motion.Far.KEEP || m.far != Motion.Far.KEEP || m.until.isNotBlank() || now.until.isNotBlank() || !scroller.turn(m)) return false
        chat.add(ChatLog.Who.TUC, "⚡ Now ${m.doing()}.")
        if (live?.orderEnded("Now ${m.doing()}.") != true && live == null) showScrolling(m)
        rest()
        return true
    }

    private fun showScrolling(m: Motion) {
        agentBar.show(stayOn = true)
        agentBar.step("${tuc.settings.wakeName.uppercase()} ▸ SCROLLING ${m.direction.name}", (if (m.until.isNotBlank()) "Looking for ${m.until}. " else "") + "Say \"stop\", or touch the screen.")
    }

    /** Scrolls, and returns what there is to say about it: "" when the page itself shows it. */
    private suspend fun scrolling(m: Motion): String {
        val long = m.far == Motion.Far.KEEP || m.far == Motion.Far.END || m.times > 2
        chat.state = ChatLog.State.ACTING
        if (long && live == null) showScrolling(m) else if (live == null) status("${tuc.settings.wakeName.uppercase()} ▸ SCROLL ${m.direction.name}", m.doing().replaceFirstChar { it.uppercase() })
        lastMotion = m
        val end = try {
            withContext(Dispatchers.IO) { scroller.go(m) { what -> onScreenNow(what) } }
        } finally {
            motionAt = android.os.SystemClock.elapsedRealtime()
            if (long && live == null && agentCancel == null && !reader.running) agentBar.dismiss()
        }
        if (end is com.tuc6.app.agent.Scroller.Ended.Found) showScreen(listOf(end.mark))
        // Stopped by the user or replaced by a new order: whoever did that has said so.
        return if (end == com.tuc6.app.agent.Scroller.Ended.Stopped) "" else com.tuc6.app.agent.Scroller.tell(m, end)
    }

    /** [what], found by its name on the screen as it is now. In screen pixels. */
    private fun onScreenNow(what: String): PlacedMark? {
        val (nodes, pkg) = ScreenEyes.elements(this)
        val m = resources.displayMetrics
        return tuc.brain().quickPoint("show me $what", Frame(FrameSource.SCREEN, m.widthPixels, m.heightPixels, null, nodes, pkg))?.marks?.firstOrNull()
    }

    /** A yes/no question: in the chat when it is open, else on the HUD strip over the app. */
    internal fun confirm(question: String, onAnswer: (Boolean) -> Unit) {
        if (chat.isOpen) { chat.ask("⚠ $question", onAnswer); return }
        agentBar.show()
        agentBar.ask("⚠ CONFIRM", question) { yes -> agentBar.dismiss(); onAnswer(yes) }
    }

    /** [aloud]: what of it is worth saying; a page that moved speaks for itself. */
    private fun quickDone(name: String, say: String, spoken: Boolean, aloud: String = say) {
        chat.add(ChatLog.Who.TUC, "⚡ $say")
        fun on() { reader.unhold(); scroller.unhold() } // what was held to listen goes on
        if (live?.orderEnded(say) == true) { on(); return }
        status("$name ▸ ⚡ DONE", say)
        // Live has the microphone now ("buksan ang live"): it would take TUC's own voice for yours and answer it.
        if (live == null && aloud.isNotBlank() && (reader.running || aloud(spoken))) voice.say(aloud) { on() } else on()
    }

    // ---- the agent: does what you order --------------------------------------------------------------

    /** [answer]: the user's reply to the question the agent stopped on. */
    fun runAgent(goal: String, spoken: Boolean, answer: String? = null, addUser: Boolean = true) {
        val earlier = chat.soFar()
        clearTheWay()
        reader.stop(silent = true)
        pendingGoal = null
        agentGoal = goal
        marks.clear()
        if (addUser) chat.add(ChatLog.Who.USER, answer ?: goal)
        val reply = chat.add(ChatLog.Who.TUC, "⟳ Working…").also { workMsg = it }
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
                runCatching { AgentLoop(tuc.client(), hands, tuc.answerLanguage, tuc.settings.agentMaxSteps).run(fullGoal, earlier.past(fullGoal, Window.LOOK)) { cancel.get() } }
                    .getOrElse { AgentResult(false, LlmErrors.friendly(it, tuc.settings.brain.model), 0) }
            }
            if (agentCancel !== cancel) return@launch // stopped or replaced: already reported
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
        if (r.needsUser) { pendingGoal = goal; if (live == null) chat.open() } // in Live, Gemini asks it aloud
        if (live?.orderEnded((if (r.ok) "Done: " else if (r.needsUser) "It needs an answer from the user: " else "It stopped: ") + r.message) == true) return
        status("${tuc.settings.wakeName.uppercase()} ▸ ${if (r.ok) "DONE" else "STOPPED"}", r.message)
        if (aloud(spoken)) voice.say(r.message)
    }

    fun hush() { if (::voice.isInitialized) voice.hush() }
    internal fun say(text: String) = voice.say(text)

    /** The STOP button: ends what is being done; with nothing to end, it ends Live. */
    fun stopAgent() {
        val was = stopAll()
        if (was.isBlank()) { if (live != null) toggleLive(); return }
        status("TUC ▸ STOPPED", "Stopped $was.")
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
            try { capture(hide = true, live = false).also { cap = it; last = it }.frame }
            catch (e: IllegalStateException) { blind()?.also { cap = it }?.frame ?: throw e }
            finally { agentBar.hideForAWhile(false) }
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
            if (cancel.get()) return "FAILED: the user stopped it"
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

    // ---- teaching: how it is done on a website or in an app, and being led through it ([GuideRun]) ------

    private fun teach(t: Teach, said: String, spoken: Boolean) {
        chat.add(ChatLog.Who.USER, said)
        if (!t.here) { learn(said, LookUp(t.goal, how = t.goal, real = Teach.real(t.goal)), spoken); return }
        // "Gabayan mo ako" after an answer about how to do something is about that, on its website.
        // In the panel over an app, "ano ang gagawin ko dito" is about that app.
        val before = if (t.goal.isBlank() && (chat.inApp || chat.isOpen && !HERE.containsMatchIn(said.lowercase()))) tuc.jarvis.lastPlan else null
        lead(before ?: Plan(t.goal), spoken, open = before != null)
    }

    /**
     * How something is done. In the chat: an answer with pictures and a button. In another app: led
     * at once when it is about the app or website in front; else the steps are found first, and then
     * it is asked whether to go there.
     */
    private fun learn(said: String, what: LookUp, spoken: Boolean) {
        job?.cancel()
        if (chat.isOpen) { job = tuc.jarvis.lookUp(said, what, spoken, addUser = false).also { it.invokeOnCompletion { scope.launch { rest() } } }; return }
        // Done by hand: there is nothing to be led through on the screen, but pictures to be seen.
        if (what.real) { findOut(said, what, spoken); return }
        if (inFront(what)) {
            lead(Plan(what.how), spoken)
            val g = guide
            scope.launch { tuc.jarvis.lookUp(said, what, spoken = false, addUser = false, quiet = true) { m -> m.extras.plan?.let { g?.learned(it) }; rest() } }
            return
        }
        status("${tuc.settings.wakeName.uppercase()} ▸ SEARCHING THE WEB", what.how)
        job = tuc.jarvis.lookUp(said, what, spoken = false, addUser = false, quiet = true) { m -> offer(m, spoken) }.also { it.invokeOnCompletion { scope.launch { rest() } } }
    }

    /** What they want to learn is about the app, or the website, that is open. */
    private fun inFront(what: LookUp): Boolean {
        val (tree, pkg) = runCatching { ScreenEyes.elements(this) }.getOrNull() ?: return false
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().lowercase() }.getOrDefault("")
        val site = Address.shown(tree, resources.displayMetrics.heightPixels).let { if (it.isBlank()) "" else Address.site(Address.host("https://$it")).substringBefore('.') }
        val words = " " + "${what.how} ${what.query} ${what.site}".lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
        return listOf(label, site).any { it.length > 2 && " $it " in words }
    }

    /** The steps are known: go there now? Without an answer the steps are in the chat all the same. */
    private fun offer(m: ChatLog.Msg, spoken: Boolean) {
        val p = m.extras.plan
        if (p == null || chat.isOpen) { showAnswer(); return }
        if (p.place.isBlank()) { lead(p, spoken); return }
        val q = "I found the steps. Shall I open ${p.place} and lead you through them?"
        if (aloud(spoken)) voice.say(q)
        confirm(q) { yes -> if (yes) lead(p, spoken, open = true) else status("${tuc.settings.wakeName.uppercase()} ▸ ANSWER", "The steps are in the chat.") }
    }

    /** Leads them through [p], on the screen in front or, with [open], on its own website or app. */
    internal fun lead(p: Plan, spoken: Boolean, open: Boolean = false) {
        if (!tuc.settings.brainReady) { chat.add(ChatLog.Who.TUC, "To lead you I need my brain first: sign in with Google in ⚙ Settings."); return }
        clearTheWay()
        reader.stop(silent = true); player.stop(silent = true); hush()
        marks.clear()
        if (live != null) stopLive() // one voice at a time
        chat.add(ChatLog.Who.SYSTEM, "GUIDE ▸ " + p.goal.ifBlank { "THIS SCREEN" })
        chat.close()
        guide = GuideRun(this, scope, p, spoken).also { it.start(open) }
        rest()
    }

    internal fun guideOver(g: GuideRun, head: String, say: String, spoken: Boolean) {
        if (guide !== g) return
        guide = null
        agentBar.dismiss()
        rest()
        status("${tuc.settings.wakeName.uppercase()} ▸ $head", say)
        if (aloud(spoken)) voice.say(say)
    }

    /** "Ikaw na lang": the agent goes on from here, and asks before anything risky as always. */
    internal fun takeOver(g: Guide) {
        val p = g.plan
        runAgent(p.goal.ifBlank { g.steps.lastOrNull()?.say ?: "finish what this screen is for" } + if (p.steps.isBlank()) "" else "\n(It is already begun on the screen in front. How it is done: ${p.steps.take(1_500)})", spoken = false, addUser = false)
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
        // The clock and the keyboard's own keys change all the time: nothing that happens in the app.
        guide?.let { g -> if (event.packageName?.toString().let { it != null && it != packageName && it != "com.android.systemui" && it != keyboard() }) g.on(event) }
    }

    private fun keyboard() = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')

    // ---- live conversation about the screen ([ScreenLive]) ----------------------------------

    val living: Boolean get() = live != null
    /** An order is being carried out, or its question waits for a yes. */
    internal val busy: Boolean get() = agentCancel != null || scroller.motion != null || agentBar.asking

    fun toggleLive(): String {
        if (live != null) { stopLive(); chat.add(ChatLog.Who.SYSTEM, "LIVE ▸ OFF"); return "" }
        if (tuc.settings.liveKeyOrBrain.isBlank()) return "Sign in with Google first (⚙ Settings ▸ 1): Live talks with Gemini."
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return "Live needs the microphone. Tap the microphone button here once to allow it."
        reader.stop(silent = true); player.stop(silent = true); hush()
        ear.pause() // Live needs the microphone
        chat.close()
        chat.state = ChatLog.State.LIVE
        chat.setLive(true)
        live = ScreenLive(this, scope).also { it.start() }
        return ""
    }

    internal fun stopLive() {
        val l = live ?: return
        live = null
        l.stop()
        if (!busy) agentBar.dismiss()
        ear.resume()
        chat.state = ChatLog.State.IDLE
        chat.setLive(false)
    }

    /** Aloud: a spoken order gets a spoken answer. During Live there is one voice, and that is Gemini's. */
    internal fun aloud(spoken: Boolean) = live == null && (spoken || tuc.settings.speak)

    // ---- seeing ------------------------------------------------------------------------------

    /** The phone allows no picture of this app (a bank, a private tab): the names on the screen, when there are enough. */
    internal fun blind(): Captured? {
        val m = resources.displayMetrics
        val (fw, fh) = ImageBudget.sizeFor(tuc.settings.brain.kind, m.widthPixels, m.heightPixels, false, false)
        val k = fw / m.widthPixels.toFloat()
        val (nodes, pkg) = ScreenEyes.elements(this)
        val f = Frame(FrameSource.SCREEN, fw, fh, null, nodes.map { it.copy(bounds = it.bounds.scale(k)) }, pkg)
        return if (com.tuc6.core.agent.TextOnly.enough(f)) Captured(f, k, Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)) else null
    }

    internal fun keyboardUp(): Boolean = runCatching { windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrDefault(false)

    /** [tree]: the screen's elements when they were just read, so they are not read twice. [sharp]: small print matters. */
    internal suspend fun capture(hide: Boolean, live: Boolean, tree: Pair<List<UiElement>, String>? = null, sharp: Boolean = false): Captured {
        chat.close() // never our own chat in the picture
        afterLeaving()
        if (hide) { root.visibility = View.INVISIBLE; tuc.head.away(true); delay(120) }
        val shot = try { ScreenEyes.screenshot(this) } finally { root.visibility = View.VISIBLE; if (hide) tuc.head.away(false) }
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
    internal fun showScreen(list: List<PlacedMark>) = show(list, 1f)

    private fun show(list: List<PlacedMark>, k: Float, forever: Boolean = false) {
        marks.lifetimeMs = if (forever) Settings.MARK_LIMIT_MS else tuc.settings.markMs
        shownK = k
        marks.show(list, mappingFor(k))
        follow(k)
    }

    /** Frame pixels (k per screen pixel) to the overlay's own pixels. */
    internal fun mapping(k: Float) = mappingFor(k)
    internal fun showMarks(list: List<PlacedMark>, k: Float) = show(list, k, forever = true)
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
        clearHead(visible)
        val want = visible && agentCancel == null && guide == null
        val chip = clearChip
        if (want && chip == null) {
            val c = HudKit.chip(this, if (marks.current.size > 1) "Clear arrows" else "Clear arrow", Glyph.CROSS, Hud.AMBER) { marks.clear() }
                .apply { background = Hud.PanelDrawable(this@TucAccessibilityService, accent = Hud.AMBER, deep = true) }
            setClearPlace()
            if (runCatching { wm.addView(c, clearPlace) }.isSuccess) clearChip = c
        } else if (!want && chip != null) { clearChip = null; runCatching { wm.removeView(chip) } }
    }

    /** The chat head moves off whatever is pointed at. */
    private fun clearHead(visible: Boolean = !marks.hidden) = tuc.head.keepClear(if (visible) marks.current.map { it.rect.scaledBy(1f / shownK) } else emptyList())

    private fun placeClear() { clearHead(); clearChip?.let { setClearPlace(); runCatching { wm.updateViewLayout(it, clearPlace) } } }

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
    internal suspend fun treeWithApp(): Pair<List<UiElement>, String>? =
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
        caption.text = "$head\n${tuc.phrase(s)}"
        caption.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
        caption.removeCallbacks(hideCaption)
        caption.postDelayed(hideCaption, (6_000L + s.length * 60L).coerceAtMost(30_000L)) // time enough to read it
        caption.post { placeClear() }
    }

    private val hideCaption = Runnable { caption.visibility = View.GONE; placeClear() }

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

        private val HERE = Regex("\\b(?:dito|rito|ito|here|this|screen)\\b")

        /** How long after a scroll "pa" and "pataas naman" are about it. */
        private const val FRESH_MS = 90_000L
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
    }
}

package com.tuc6.app.chat

import android.Manifest
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.SystemClock
import com.tuc6.app.TucApp
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.AccessGuard
import com.tuc6.app.agent.Apps
import com.tuc6.app.agent.Privileged
import com.tuc6.app.agent.QuickHands
import com.tuc6.app.agent.ShellPhone
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.read.Reader
import com.tuc6.app.voice.Names
import com.tuc6.app.voice.HowSaid
import com.tuc6.app.voice.Voice
import com.tuc6.app.wake.Chime
import com.tuc6.app.wake.WakeEar
import com.tuc6.app.wake.WakeService
import com.tuc6.core.talk.Across
import com.tuc6.core.talk.Handoff
import com.tuc6.core.talk.Notes
import com.tuc6.core.talk.TalkIntent
import com.tuc6.core.talk.Window
import com.tuc6.core.agent.AgentEvent
import com.tuc6.core.agent.AgentLoop
import com.tuc6.core.agent.AgentResult
import com.tuc6.app.agent.Scroller
import com.tuc6.core.agent.Halt
import com.tuc6.core.agent.Coming
import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Motion
import com.tuc6.core.agent.Now
import com.tuc6.core.agent.Own
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.YesNo
import com.tuc6.core.hear.Sound
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.Sentences
import com.tuc6.core.agent.Spoken
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Teach
import com.tuc6.core.agent.Wake
import com.tuc6.core.hear.Hearing
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.memory.Memory
import com.tuc6.core.memory.MemoryIntent
import com.tuc6.core.model.Rect
import com.tuc6.core.read.PageText
import com.tuc6.core.read.ReadIntent
import com.tuc6.core.read.Reading
import com.tuc6.core.web.Extras
import com.tuc6.core.web.Lesson
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Plan
import com.tuc6.core.web.Rich
import com.tuc6.core.web.Study
import com.tuc6.core.web.Web
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the chat screen talks to. With TUC on in Accessibility everything goes to the service (it
 * sees and points). Without it, Jarvis still answers like any LLM chat, runs the instant commands,
 * and does orders through Shizuku or root ([ShellPhone]); first, if it may, it turns TUC back on.
 */
class Jarvis(private val app: TucApp) {
    private val log get() = app.chat
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, t ->
        app.recordError(t)
        runCatching { log.state = ChatLog.State.IDLE; log.add(ChatLog.Who.SYSTEM, "⚠ Error: ${t.message?.take(140)}") }
    })
    private val quickHands by lazy { QuickHands(app) { TucAccessibilityService.instance } }
    private val voice by lazy { Voice(app) }

    /** Back in the chat: a Filipino voice may have been added to the phone, or another one chosen. */
    // ---- reading an answer aloud ---------------------------------------------------------------------

    private var readMsg: ChatLog.Msg? = null
    private val reader: Reader by lazy {
        Reader(voice, show = {}, caption = { h, _ -> log.setStatus(h) }, onEnd = { _, _ -> log.setStatus(""); readMsg.also { readMsg = null }?.touch() })
    }
    /** The answer being read aloud, for its button. */
    fun reads(m: ChatLog.Msg) = readMsg === m
    val talking: Boolean get() = readMsg != null

    /** What TUC is doing now, in words, wherever it does it; "" for nothing. */
    fun doing(): String = TucAccessibilityService.instance?.doing() ?: when {
        app.scroller.motion != null -> app.scroller.motion!!.doing()
        agentCancel != null -> "carrying out an order"
        talking -> "reading aloud"
        thought?.isActive == true -> "working on what was asked"
        illustrates -> "getting the pictures ready"
        else -> ""
    }

    /** No more talking, reading or answering. */
    fun quiet() { talk++; thought?.cancel(); thought = null; reader.stop(); voice.hush() }

    /** The button under an answer: reads all of it, or stops. */
    fun readAloud(m: ChatLog.Msg) {
        if (readMsg === m) { reader.stop(); return }
        hold(); reader.stop()
        TucAccessibilityService.instance?.hush()
        val r = Reading(PageText.fromText(m.plain.replace(ChatLog.NOT_SAID, ""), NOWHERE))
        if (r.size == 0) return
        readMsg = m
        reader.start(r)
        m.touch()
    }

    /** "Basahin mo ang sagot mo." */
    fun readAnswer(said: String) {
        val m = log.messages.lastOrNull { it.who == ChatLog.Who.TUC && it.question == null && !it.text.startsWith("⟳") }
        log.add(ChatLog.Who.USER, said)
        if (m == null) reply("I have not answered anything yet.", spoken = true) else if (!reads(m)) readAloud(m)
    }

    /** "Pause", "continue", "again", "stop"... while an answer is read aloud. True when it was one of those. */
    fun readerTook(said: String): Boolean {
        if (!reader.running) return false
        val c = ReadIntent.command(said) ?: run { reader.stop(); return false }
        log.add(ChatLog.Who.USER, said)
        reader.command(c)
        return true
    }

    /** The name was called: no more talking, listen. */
    fun hold() { talk++; reader.hold(); voice.hush() }
    /** Nothing was asked after all. */
    fun unhold() = reader.unhold()
    /** Each spoken answer has its number; [hold] makes the rest of an older one stay silent. */
    private var talk = 0

    fun refreshVoice() { voice.refresh(); TucAccessibilityService.instance?.refreshVoice() }
    @Volatile private var agentCancel: AtomicBoolean? = null

    // ---- hearing ---------------------------------------------------------------------------------------

    private val chime by lazy { Chime() }
    /** Listens for the wake name while TUC is off in Accessibility; while it is on, the service has its own. */
    private var ownEar: WakeEar? = null
    /** Whichever ear is listening for the name now. */
    val ear: WakeEar? get() = TucAccessibilityService.instance?.earOrNull ?: ownEar?.takeIf { it.running }

    /** Held here: SharedPreferences keeps only a weak reference. */
    private val wakeSettings = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key?.startsWith("wake.") == true) applyWake() }
    init { app.settings.watch(wakeSettings) }

    /** Starts or stops the app's own ear to match the settings. One microphone, one ear: the service's goes first. */
    fun applyWake() {
        val s = app.settings
        val listen = s.wakeOn && TucAccessibilityService.instance == null && (log.inApp || WakeService.running) &&
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!listen) { ownEar?.release(); ownEar = null; return }
        val e = ownEar ?: WakeEar(app, object : WakeEar.Callbacks {
            override fun onSpotted() { log.state = ChatLog.State.LISTENING }
            override fun onLost() { if (log.state == ChatLog.State.LISTENING) log.state = ChatLog.State.IDLE }
            override fun onHeard(command: String) = called(command)
            override fun stoppable() = (agentCancel != null || app.scroller.motion != null) && !voice.speaking
            override fun onStop() { if (doing().isNotBlank()) halted("stop", spoken = true) }
        }).also { ownEar = it }
        e.follow(s, listen = true)
    }

    private fun called(command: String) {
        hold()
        if (command.isNotBlank()) { ownEar?.resume(); send(Hearing.repair(command, Names.now()), spoken = true); return }
        if (agentCancel != null) { halted("", spoken = true); ownEar?.resume(); return }
        if (app.settings.wakeSayReply) voice.say("Yes?") { listen() } else listen()
    }

    /** Another part of the app needs the microphone (the camera's mic button, Live); then [freeEar]. */
    fun holdEar() { ear?.pause() }
    fun freeEar() { (TucAccessibilityService.instance?.earOrNull ?: ownEar)?.resume() }

    /** The microphone button, or the name was called: hears one order and does it. */
    fun listen() {
        TucAccessibilityService.instance?.let { it.askByVoice(); return }
        hold()
        hear(voice, ownEar, onNothing = { log.setStatus(it); unhold() }) { send(it, spoken = true) }
    }

    /**
     * One spoken order into [onText]. The name ear lets go of the microphone first, and the chime
     * sounds when the microphone is really open: what you say after it is not lost. An order said in
     * the same breath as the name is already being recorded by that ear, and is taken over from it.
     */
    fun hear(voice: Voice, ear: WakeEar?, onPartial: (String) -> Unit = {}, onNothing: (String) -> Unit, onText: (String) -> Unit) {
        val had = ear?.running == true // also when it just let go, having heard the name
        val tape = ear?.takeTape()
        if (tape == null) ear?.pause()
        GeminiSetup.warm(app.settings) // while you speak, the line to Gemini is opened
        Names.warm(app)
        log.state = ChatLog.State.LISTENING
        fun over() { if (log.state == ChatLog.State.LISTENING) log.state = ChatLog.State.IDLE; ear?.resume() }
        voice.listen(
            onReady = { chime.play() },
            onPartial = { log.heard = it; onPartial(it) },
            onLevel = { log.level = it; log.whisper = voice.whispered },
            onError = { over(); onNothing(it) },
            afterMs = if (had) MIC_FREE_MS else 0,
            tape = tape,
            onAgain = { ear?.pause() }, // the phone's recognizer needs the microphone
        ) { over(); onText(it) }
    }

    // ---- asking ----------------------------------------------------------------------------------------

    /** Everything typed or said in the chat screen. */
    fun send(text: String, spoken: Boolean = false) {
        val t = text.trim()
        app.heard(t)
        if (!spoken) HowSaid.said(whispered = false)
        if (t.isEmpty() || Halt.parse(t) == null && readerTook(t)) return
        TucAccessibilityService.instance?.let { it.fromApp(t, spoken); return }
        scope.launch {
            // Allowed to (through Shizuku or root, once): turn TUC back on, then everything works as usual.
            val back = withContext(Dispatchers.IO) { AccessGuard.heal(app) }
            val svc = TucAccessibilityService.instance
            if (back && svc != null) svc.fromApp(t, spoken) else withoutAccessibility(t, spoken)
        }
    }

    private var lastMotion: Motion? = null

    private fun withoutAccessibility(text: String, spoken: Boolean) {
        val said = Wake.command(text, app.settings.wakeName)?.takeIf { it.isNotBlank() } ?: text
        if (chose(said, spoken)) return
        log.messages.lastOrNull { it.who == ChatLog.Who.TUC }?.takeIf { it.question != null }?.let { m -> YesNo.of(said)?.let { log.add(ChatLog.Who.USER, said); log.answer(m, it); return } }
        (Halt.parse(said) ?: Halt().takeIf { doing().isNotBlank() && Halt.meant(said) })?.let { h ->
            halted(if (h.then.isBlank()) said else "", spoken && h.then.isBlank())
            if (h.then.isNotBlank()) withoutAccessibility(h.then, spoken)
            return
        }
        MemoryIntent.parse(said)?.let { log.add(ChatLog.Who.USER, said); memo(it, spoken); return }
        if (TalkIntent.parse(said)?.let { chats(it, said, spoken) } == true) return
        // "Hanapin mo ang pinag-usapan natin": that stands in the chats, on no website.
        val back = TalkIntent.asksBack(said)
        ReadIntent.parse(said)?.let {
            if (it.what == ReadIntent.What.ANSWER) { readAnswer(said); return }
            log.add(ChatLog.Who.USER, said)
            reply("To read other apps aloud, TUC must be on in Accessibility. To read something in front of you, open the camera here and tap \"Read\".", spoken)
            return
        }
        Teach.of(said)?.takeUnless { back }?.let { t ->
            val p = if (t.here) t.goal.takeIf { it.isNotBlank() }?.let { Plan(it) } ?: lastPlan ?: Plan("") else null
            if (p == null) learn(said, LookUp(t.goal, how = t.goal, real = Teach.real(t.goal)), spoken, addUser = true) else { log.add(ChatLog.Who.USER, said); guide(p, spoken) }
            return
        }
        LookUp.of(said)?.takeUnless { back }?.let { thought = lookUp(said, it, spoken); return }
        QuickCommand.parse(said, app.scroller.motion ?: lastMotion)?.let { quick(it, said, spoken); return }
        val mode = if (back) Router.Mode.CHAT else Router.inApp(said) { onPhone(it) }
        if (!app.settings.brainReady || mode == Router.Mode.POINT || mode == Router.Mode.TEACH) { log.add(ChatLog.Who.USER, said); follow(said, spoken, mode); return }
        thought?.cancel()
        val now = now()
        log.add(ChatLog.Who.USER, said)
        thought = think(said, now, spoken) { wish ->
            when (wish) {
                is Mind.Wish.Do -> wish.orders.forEach { quick(it, said, spoken, addUser = false) }
                is Mind.Wish.Work -> follow(wish.goal, spoken, Router.Mode.DO)
                is Mind.Wish.Show, is Mind.Wish.See, is Mind.Wish.Read -> follow(said, spoken, Router.Mode.POINT)
                is Mind.Wish.Talk -> chat(said, spoken, addUser = false)
                is Mind.Wish.Find, is Mind.Wish.Learn -> learn(said, (wish as? Mind.Wish.Find)?.what ?: (wish as Mind.Wish.Learn).what, spoken, addUser = false)
                is Mind.Wish.Lead -> guide(lastPlan ?: Plan(wish.goal), spoken)
                is Mind.Wish.Ask -> reply(wish.question, spoken)
                is Mind.Wish.Which -> which(wish, spoken)
                is Mind.Wish.Memo -> memo(wish.what, spoken)
                Mind.Wish.Stop -> halted("", spoken)
                null -> follow(said, spoken, mode)
            }
        }
    }

    // ---- thinking: one question to the AI, which acts or answers ---------------------------------------

    private var thought: Job? = null
    /** What the AI thought of an order while hearing it ([SmartEars]): then it need not be asked again. */
    private var foreseen: Triple<String, Coming, Long>? = null
    /** [reply] may still be on its way: it is shown as it comes. */
    fun foresee(said: String, reply: Coming) { foreseen = Triple(said, reply, SystemClock.elapsedRealtime()) }
    private fun foreseen(said: String): Coming? = foreseen?.takeIf { it.first.trim() == said.trim() && SystemClock.elapsedRealtime() - it.third < 5_000 }?.second.also { foreseen = null }
    /** Only the words of an order are wanted (the camera has its own way of answering). */
    @Volatile var wordsOnly = false

    /** What is going on, so that few words are enough. */
    fun now(): Now = TucAccessibilityService.instance?.now() ?: Now(doing())

    /**
     * Asks the AI once: words are shown, and spoken, as they are written; anything to be done goes
     * to [act] (null: the reply made no sense). What the user said is in the chat already.
     */
    fun think(said: String, now: Now, spoken: Boolean, act: (Mind.Wish?) -> Unit): Job {
        val soFar = log.soFar()
        val before = log.state
        val answer = log.add(ChatLog.Who.TUC, "⟳ …")
        if (before != ChatLog.State.ACTING) log.state = ChatLog.State.THINKING
        val aloud = if (spoken || app.settings.speak) Sentences() else null
        var first = true
        var written = false
        var wanted = true
        val mine = ++talk
        fun speak(soFar: String, done: Boolean) = aloud?.next(soFar, done)?.forEach { if (mine == talk) { voice.say(it, add = !first); first = false } }
        val ready = foreseen(said)
        val how = HowSaid.now
        return scope.launch {
            try {
                // Not waited for when stopped: the reply may still be on its way, and is then dropped.
                val r = scope.async(Dispatchers.IO) {
                    val show = { t: String -> scope.launch { if (wanted && log.has(answer)) { written = true; answer.text = t; speak(t, done = false) } }; Unit }
                    // What was thought while hearing it counts; when that broke off, the words are asked about.
                    val early = ready?.let { runCatching { it.follow(show) } }
                    if (early != null && early.isSuccess) early else runCatching { app.brain().reply(said, now.copy(past = soFar.past(said)), Names.now().apps, about(), how, show) }
                }.await()
                wanted = false
                ensureActive()
                if (before != ChatLog.State.ACTING) log.state = ChatLog.State.IDLE
                r.onSuccess {
                    when (it) {
                        is Mind.Reply.Say -> { answer.text = it.text; kept(it.keep, answer); speak(it.text, done = true) }
                        is Mind.Reply.Act -> { if (!written) log.remove(answer); kept(it.keep, null); act(it.wish) }
                        null -> { if (!written) log.remove(answer); act(null) }
                    }
                }.onFailure { answer.text = "⚠ ${LlmErrors.friendly(it, app.settings.brain.model)}" }
            } catch (e: CancellationException) {
                wanted = false
                if (answer.text.startsWith("⟳")) log.remove(answer)
                throw e
            }
        }
    }

    /**
     * "Mag-research ka ng balita sa AI", "turuan mo ako gumawa ng GitHub account": looked up on the web
     * right now. For news, the headlines told in a few points; for the rest, the best pages are read,
     * pictures are found and looked at, and the answer is written with them, saying where it is from.
     * When it is about how to do something, a button then leads through it on the real website or app.
     * [quiet]: not aloud, whatever the settings say. [onDone] gets the finished answer.
     */
    fun lookUp(said: String, what: LookUp, spoken: Boolean, addUser: Boolean = true, quiet: Boolean = false, onDone: (ChatLog.Msg) -> Unit = {}): Job {
        val before = log.soFar()
        if (addUser) log.add(ChatLog.Who.USER, said)
        val answer = log.add(ChatLog.Who.TUC, "⟳ Searching the web…")
        log.state = ChatLog.State.THINKING
        val aloud = if (!quiet && (spoken || app.settings.speak)) Sentences() else null
        val how = what.how.isNotBlank()
        var first = true
        val mine = ++talk
        fun speak(soFar: String, done: Boolean) {
            // Only what comes before the steps, or the pictures, is spoken; those are read, or shown one by one.
            val steps = FIRST_STEP.find(soFar)?.range?.first
            aloud?.next(Rich.shown(if (steps != null) soFar.substring(0, steps) else soFar), done || steps != null)?.forEach { if (mine == talk) { voice.say(it, add = !first); first = false } }
        }
        var wanted = true
        return scope.launch {
            try {
                fun stage(s: String) { scope.launch { if (wanted && log.has(answer) && answer.text.startsWith("⟳")) answer.text = "⟳ $s" } }
                val brain = app.settings.brainReady
                // A page in Tagalog on it is rare: the search goes in the words such pages use.
                val l = if (how && brain && what.query == what.how) withTimeoutOrNull(5_000) { scope.async(Dispatchers.IO) { runCatching { app.brain().searchFor(what.how, before.past(said, Window.LOOK)) }.getOrNull() }.await() } ?: what else what
                // Asked in Tagalog, most of the web is only found in other words: Gemini thinks of them while the search is on its way.
                val words = if (brain && l.more.isEmpty() && !how && !l.quick && !l.news && Spoken.filipino(l.query) == true) ({ app.brain().wordings(l.query) }) else null
                val found = scope.async(Dispatchers.IO) { Study(app.web, wordings = words).find(l, onPics = { if (brain) app.pictures.warm(it) }) { stage(it) } }.await()
                ensureActive()
                // With nothing found Gemini still answers what it knows, and says that it is from memory; not so for news and pictures.
                val none = if (l.pictures) found.empty else found.hits.isEmpty()
                if (none && (!brain || l.news || l.pictures)) {
                    log.state = ChatLog.State.IDLE
                    answer.text = if (l.pictures) "I found no fitting picture just now. Open it in Google to see more." else "I found nothing on that just now. Check the internet, or open it in Google."
                    answer.link = Web.googlePage(l)
                    if (aloud != null) voice.say(answer.text)
                    onDone(answer)
                    return@launch
                }
                // Where it comes from is there to be opened while the answer is still being written.
                if (found.sources.isNotEmpty()) answer.extras = Extras(sources = found.sources)
                if (found.pics.isNotEmpty() && brain) stage("Looking at ${found.pics.size} pictures…")
                val (pics, sheet) = if (brain) scope.async(Dispatchers.IO) { runCatching { app.pictures.sheet(found.pics) }.getOrDefault(emptyList<com.tuc6.core.web.Pic>() to null) }.await() else emptyList<com.tuc6.core.web.Pic>() to null
                ensureActive()
                val extras = Extras(pics, found.sources, lesson = true)
                val teach = how || l.explain
                val lessons = Lessons(app)
                if (brain) stage(if (found.sources.size > 1) "Writing it from ${found.sources.size} websites…" else "Writing…")
                val apps = if (how) Names.now().apps else emptyList()
                val r = scope.async(Dispatchers.IO) {
                    runCatching {
                        val show = { soFar: String -> scope.launch { if (wanted && log.has(answer)) { if (answer.extras !== extras) answer.extras = extras; answer.text = soFar; speak(soFar, done = false) } }; if (teach) lessons.foresee(l, soFar, pics.size) }
                        app.brain().write(said, l, found, pics, sheet, apps, before.past(said, Window.LOOK), show)
                    }
                }.await()
                wanted = false
                ensureActive()
                log.state = ChatLog.State.IDLE
                val text = r.getOrNull().orEmpty()
                if (text.isNotBlank()) {
                    val screen = how && !l.real
                    answer.extras = if (screen) extras.copy(plan = Rich.plan(l.how, said, text, found.hits)) else extras
                    val bare = text.replace(Regex("\\s*\\[\\[\\s*(?:open|app)\\b[^\\]]*]]\\s*$"), "")
                    answer.text = if (teach) Lesson.complete(bare) else bare
                    speak(text, done = true)
                    if (aloud != null && log.isOpen && FIRST_STEP.containsMatchIn(text)) voice.say(if (screen) "The steps are here. Say \"guide me\" and I lead you through them." else "The pictures are here. Tap Play lesson and I explain them one by one.", add = true)
                    if (Lesson.has(answer.text)) illustrate(answer, lessons, l, said, pics)
                } else if (found.hits.isNotEmpty()) {
                    answer.extras = extras.copy(pics = emptyList())
                    answer.text = app.phrase("This is what I found:") + "\n" + Web.list(found.hits)
                    if (aloud != null) voice.say("This is what I found:")
                } else answer.text = "⚠ ${LlmErrors.friendly(r.exceptionOrNull() ?: java.io.IOException(), app.settings.brain.model)}"
                answer.link = Web.googlePage(l)
                onDone(answer)
            } catch (e: CancellationException) {
                wanted = false
                if (answer.text.startsWith("⟳")) log.remove(answer)
                throw e
            }
        }
    }

    /** The pictures being made ready for answers whose words are there already. */
    private val illustrating = HashMap<ChatLog.Msg, Job>()
    private fun illustrate(answer: ChatLog.Msg, with: Lessons, l: LookUp, said: String, pics: List<com.tuc6.core.web.Pic>) {
        illustrating[answer] = scope.launch {
            val mine = coroutineContext[Job]
            runCatching { with.fill(l, l.how.ifBlank { said }, answer.text, pics) { cards -> scope.launch { if (mine?.isActive == true && log.has(answer)) answer.extras = answer.extras.copy(cards = cards) } } }
            // After the last of those.
            if (mine?.isActive == true) { kotlinx.coroutines.yield(); settle(answer) }
        }
    }
    private fun settle(m: ChatLog.Msg) { illustrating.remove(m); if (log.has(m)) m.extras = m.extras.settled() }
    /** Pictures are still being looked for or drawn. */
    val illustrates: Boolean get() = illustrating.isNotEmpty()
    /** Those that are there stay; what still comes back for the others is not wanted any more. */
    fun stopPictures() { for ((m, job) in illustrating.toMap()) { job.cancel(); settle(m) } }

    /** The button under an answer in words: the same, taught with pictures. */
    fun withPictures(question: String) {
        thought?.cancel()
        thought = lookUp(question, LookUp(LookUp.bare(question).trimEnd('?', '.', ' ').take(200), explain = true), spoken = false)
    }

    /** One picture of a lesson explained aloud; [onDone] when that is said (or was cut off). */
    fun hushed() { talk++; voice.hush() }
    fun tell(text: String, onDone: () -> Unit) { talk++; reader.stop(); voice.say(text, onDone = onDone) }

    /** "Turuan mo ako…": how it is done, in the chat, with pictures; the button under it leads through it. */
    private fun learn(said: String, what: LookUp, spoken: Boolean, addUser: Boolean) { thought?.cancel(); thought = lookUp(said, what, spoken, addUser) }

    /** What the last answer explained how to do, if that was not long ago: "gabayan mo ako" is about it. */
    val lastPlan: Plan? get() = log.messages.takeLast(6).lastOrNull { it.extras.plan != null }?.takeIf { System.currentTimeMillis() - it.time < 45 * 60_000 }?.extras?.plan

    /** The button under a how-to: led through it on the website or in the app itself. */
    fun guide(p: Plan, spoken: Boolean = false) {
        val svc = TucAccessibilityService.instance
        if (svc != null) { svc.lead(p, spoken, open = true); return }
        scope.launch {
            if (withContext(Dispatchers.IO) { AccessGuard.heal(app) }) TucAccessibilityService.instance?.let { it.lead(p, spoken, open = true); return@launch }
            reply("To lead you on the screen, TUC must be on in Accessibility. Tap \"Turn on\".", spoken)
        }
    }

    /** What the user said is in the chat already. */
    private fun follow(said: String, spoken: Boolean, mode: Router.Mode) {
        when (mode) {
            Router.Mode.CHAT -> chat(said, spoken, addUser = false)
            Router.Mode.DO ->
                if (Privileged.ready()) agent(said, spoken)
                else reply("To do this I need TUC on in Accessibility, or Shizuku (or root). Open ⚙ Settings.", spoken)
            Router.Mode.POINT, Router.Mode.TEACH ->
                reply("To point on the screen, TUC must be on in Accessibility. ⚙ Settings ▸ \"Turn on TUC\"" +
                    if (Privileged.ready()) ", or tap \"Give TUC full control\" and I turn it on myself." else ".", spoken)
        }
    }

    // ---- answers in words ------------------------------------------------------------------------

    /** The chat as any LLM chat: no screen, no marks. Also used by the service for questions typed in the app. */
    fun chat(question: String, spoken: Boolean, addUser: Boolean = true) {
        val before = log.soFar()
        if (addUser) log.add(ChatLog.Who.USER, question)
        val reply = log.add(ChatLog.Who.TUC, "⟳ …")
        log.state = ChatLog.State.THINKING
        // The answer shows, and is spoken, sentence by sentence while Gemini is still writing it.
        val aloud = if (spoken || app.settings.speak) Sentences() else null
        var first = true
        val mine = ++talk
        fun speak(soFar: String, done: Boolean) = aloud?.next(soFar, done)?.forEach { if (mine == talk) { voice.say(it, add = !first); first = false } }
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { app.brain().chat(question, before.past(question), about()) { soFar -> scope.launch { reply.text = soFar; speak(soFar, done = false) } } }
            }
            log.state = ChatLog.State.IDLE
            r.onSuccess { reply.text = it.ifBlank { "(No answer.)" }; speak(it, done = true) }
                .onFailure { reply.text = "⚠ ${LlmErrors.friendly(it, app.settings.brain.model)}" }
        }
    }

    /** What this phone and TUC can do now, for the chat model. */
    fun about(): String {
        val battery = runCatching { app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrNull()
        return listOf(
            "Today is " + SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", Locale.US).format(Date()) + ".",
            if (battery != null) "Battery: $battery%." else "",
            "Accessibility (seeing and pointing): " + if (TucAccessibilityService.instance != null) "on." else "off.",
            "Shell rights: " + Privileged.via().label.ifBlank { "none (no Shizuku or root)" } + ".",
        ).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun reply(text: String, spoken: Boolean) {
        log.add(ChatLog.Who.TUC, text)
        if (spoken) voice.say(text)
    }

    private fun onPhone(subject: String): Boolean =
        Apps.find(app, subject) != null || SETTING_WORDS.containsMatchIn(subject.lowercase())

    // ---- his memory of you -----------------------------------------------------------------------------

    /**
     * Said to his memory ("tandaan mo na…", "kalimutan mo…", "ano ang naaalala mo tungkol sa akin"):
     * done at once, on the phone. What the user said is in the chat already.
     */
    internal fun memo(i: MemoryIntent, spoken: Boolean) {
        val m = app.memories
        val s = app.settings
        fun tell(text: String, memory: String? = null) { log.add(ChatLog.Who.TUC, text).also { if (memory != null) it.memory = memory }; if (spoken) voice.say(text) }
        fun sure(question: String, yes: () -> Unit) {
            val then: (Boolean) -> Unit = { if (it) yes() else tell("OK, I keep it.") }
            if (spoken) voice.say(question)
            TucAccessibilityService.instance?.confirm(question, then) ?: log.ask("⚠ $question", then)
        }
        if (i is MemoryIntent.Speak) {
            i.loud?.let { s.loudVoice = it }
            i.pace?.let { s.voicePace = it }
            tell(if (i.loud == true) "OK, I will speak louder from now on." else if (i.loud == false) "OK, I will speak at the normal loudness." else if (i.pace!! < 1f) "OK, I will speak more slowly from now on." else if (i.pace!! > 1f) "OK, I will speak faster from now on." else "OK, I will speak at the normal speed.")
            return
        }
        if (!m.on && i is MemoryIntent.Remember) { tell("My memory is off. Turn it on here.", ""); return }
        val facts = m.all.facts
        when (i) {
            is MemoryIntent.Remember -> when (val r = m.keep(i.fact)) {
                is Memory.Kept.Added -> tell("I will remember that: ${Memory.back(r.fact.text)}." + (r.instead?.let { " No longer: ${Memory.back(it.text)}." }.orEmpty()), "")
                is Memory.Kept.Known -> tell("I know that already: ${Memory.back(r.fact.text)}.", "")
                Memory.Kept.Secret -> tell("I never keep passwords, codes or card numbers. Please keep them in a password manager.")
                Memory.Kept.Full -> tell("My memory is full. Forget something first.", "")
                Memory.Kept.Nothing -> tell("What should I remember?")
            }
            MemoryIntent.Tell -> if (facts.isEmpty()) tell("I remember nothing about you yet. Tell me, for example: \"tandaan mo na si Ana ang kapatid ko\".", "") else {
                val latest = facts.reversed().map { Memory.back(it.text) }
                log.add(ChatLog.Who.TUC, app.phrase("This is what I remember about you:") + "\n" + latest.take(TOLD).joinToString("\n") { "- $it" } + if (latest.size > TOLD) "\n…" else "").memory = ""
                if (spoken) { voice.say("This is what I remember about you:"); latest.take(SPOKEN).forEach { voice.say("$it.", add = true) } }
            }
            is MemoryIntent.Forget -> m.all.about(i.what).let { them ->
                fun gone() { m.forget(them); tell("Forgotten: ${them.joinToString("; ") { Memory.back(it.text) }}.") }
                if (them.isEmpty()) tell("I remember nothing about \"${i.what}\".", "") else if (them.size == 1) gone()
                else sure("Forget all ${them.size} of these: ${them.joinToString("; ") { Memory.back(it.text) }}?") { gone() }
            }
            MemoryIntent.ForgetLast -> m.latest?.let { m.forget(listOf(it)); tell("Forgotten: ${Memory.back(it.text)}.") } ?: tell("What should I forget? Name it, or take it out here.", "")
            MemoryIntent.ForgetAll -> if (facts.isEmpty()) tell("I remember nothing about you.") else sure("Forget everything I remember about you?") { m.clear(); tell("OK, I remember nothing about you any more.") }
            is MemoryIntent.Speak -> Unit
        }
    }

    // ---- the conversations themselves ------------------------------------------------------------------

    /** "Bagong chat", "ituloy natin ang usapan natin kahapon", "burahin ang usapan natin". False: it is about something else. */
    internal fun chats(i: TalkIntent, said: String, spoken: Boolean): Boolean {
        fun tell(text: String) { log.add(ChatLog.Who.TUC, text); if (spoken) voice.say(text) }
        when (i) {
            is TalkIntent.New -> if (i.carry && !log.chat.empty) { carryOn(); if (spoken) voice.say("OK, a new chat. I still know what we talked about.") } else { log.fresh(); if (spoken) voice.say("OK, a new chat.") }
            is TalkIntent.Show -> { app.startActivity(HistoryActivity.intent(app, i.about)); if (spoken) voice.say("Here are our chats.") }
            is TalkIntent.Resume -> {
                log.add(ChatLog.Who.USER, said)
                scope.launch {
                    val found = withContext(Dispatchers.IO) { log.others(i.span).let { all -> if (i.about.isBlank()) all.maxByOrNull { it.at } else Across.rank(all, i.about).firstOrNull() } }
                    if (found == null || !log.open(found.id)) { tell(if (i.about.isNotBlank()) "I found no earlier chat about \"${i.about}\"." else if (i.span != null) "I found no chat from that time." else "There is no earlier chat yet."); return@launch }
                    if (!log.isOpen) bringChat()
                    if (spoken) voice.say("Here it is: ${found.title}. Let us go on.")
                }
            }
            is TalkIntent.Delete -> {
                // "Delete this chat" over another app is about that app's.
                if (!i.ours && !log.isOpen) return false
                val question = if (i.all) "Delete all our chats from this phone?" else "Delete this chat from this phone?"
                val then: (Boolean) -> Unit = { yes -> if (yes) { if (i.all) log.deleteAll() else log.clear(); if (spoken) voice.say("Deleted.") } else tell("OK, I keep it.") }
                log.add(ChatLog.Who.USER, said)
                if (spoken) voice.say(question)
                TucAccessibilityService.instance?.confirm(question, then) ?: log.ask("⚠ $question", then)
            }
        }
        return true
    }

    /** A new conversation that knows what [from] was about: notes of the phone's own at once, and the AI's as soon as they are written. */
    fun carryOn(from: Chat = log.chat) {
        val title = from.name
        val turns = from.turns
        log.fresh(Handoff.carry(title, Handoff.rough(from.notes, turns), turns), title)
        val next = log.chat
        scope.launch {
            val taken = withContext(Dispatchers.IO) { NoteKeeper.whole(app, from) }
            if (next.notes.upTo == 0L && taken.text.isNotBlank()) { next.notes = Notes(Handoff.carry(title, taken.text, turns), 0); log.chat.takeIf { it === next }?.let { log.renew(it) } }
        }
    }

    /** What the AI found worth keeping in what was said in passing. Under [answer] when there is one; else on a line of its own. */
    private fun kept(fact: String, answer: ChatLog.Msg?) {
        if (fact.isBlank() || !app.memories.on) return
        val r = app.memories.keep(fact) as? Memory.Kept.Added ?: return
        if (answer != null) answer.memory = r.fact.text else log.add(ChatLog.Who.SYSTEM, "✓ Remembered: ${r.fact.text}")
    }

    // ---- TUC's own parts, and names that were not clear ------------------------------------------------

    /** "Buksan ang live", "camera ni Jarvis", "settings mo". Returns what to say about it. Main thread. */
    fun own(c: QuickCommand.Mine): String {
        val svc = TucAccessibilityService.instance
        fun screen(of: Class<*>): String {
            app.startActivity(android.content.Intent(app, of).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            return "Opened ${c.part.title}."
        }
        return when (c.part) {
            Own.LIVE -> when {
                svc == null -> if (c.on) "Live sees your screen, so TUC must be on in Accessibility first. Tap \"Turn on\"." else "Live is off."
                c.on == svc.living -> if (c.on) "Live is already on: just talk." else "Live is off."
                else -> { val why = svc.toggleLive(); why.ifBlank { if (c.on) "Live is on: just talk." else "Live is off." } }
            }
            Own.CAMERA -> screen(com.tuc6.app.camera.CameraActivity::class.java)
            Own.SETTINGS -> screen(com.tuc6.app.MainActivity::class.java)
            Own.CHAT -> screen(ChatActivity::class.java)
            Own.HEAD -> app.head.turn(c.on).also { if (c.on && app.head.lacks) runCatching { app.startActivity(app.head.permission()) } }
        }
    }

    /**
     * An app is to be opened or closed, and none has that name. When some sound like it, which one is
     * asked; nothing is opened on a guess. False: go on as usual (it may be something on the screen).
     */
    internal fun unclear(cmd: QuickCommand, spoken: Boolean): Boolean {
        val name = (cmd as? QuickCommand.OpenApp)?.name ?: (cmd as? QuickCommand.ForceStop)?.app ?: return false
        val near = Hearing.near(name, Names.now(), HowSaid.now)
        if (near.isEmpty()) return false
        choose(name, near, cmd is QuickCommand.ForceStop, spoken)
        return true
    }

    /** The AI named an app that sounds nothing like what was said. */
    internal fun which(w: Mind.Wish.Which, spoken: Boolean) {
        val options = Hearing.options(w.name, w.app, Names.now(), HowSaid.now)
        if (options.isEmpty()) reply("There is no \"${w.name}\" app on this phone.", spoken)
        else choose(w.name, options, w.order is QuickCommand.ForceStop, spoken)
    }

    /** Asks which of [options] was meant by [name]: a tap or a word answers, and is remembered for the next time it sounds like that. */
    private fun choose(name: String, options: List<String>, close: Boolean, spoken: Boolean) {
        log.state = ChatLog.State.IDLE
        val question = "I heard \"$name\". Which one do you mean?"
        log.choose(question, options) { picked ->
            if (picked == null) return@choose
            Names.learn(app, name, picked)
            val order = "${if (close) "isara" else "buksan"} ang $picked"
            val cmd = QuickCommand.parse(order) ?: return@choose
            TucAccessibilityService.instance?.let { it.quick(cmd, order, spoken, addUser = false); return@choose }
            quick(cmd, order, spoken, addUser = false)
        }
        TucAccessibilityService.instance?.status("TUC ▸ WHICH ONE?", options.joinToString("  ·  "))
        if (spoken) voice.say("Which one: ${options.joinToString(", ")}?") { if (log.choice != null && log.state == ChatLog.State.IDLE) listen() }
    }

    /** [said] answers the question [choose] asked. Anything else is a new order, and the question is dropped. */
    internal fun chose(said: String, spoken: Boolean): Boolean {
        val (words, options) = doubt.also { doubt = null } ?: (null to emptyList())
        if (words == said && options.isNotEmpty()) {
            log.add(ChatLog.Who.USER, said)
            val o = QuickCommand.parse(said)
            choose((o as? QuickCommand.OpenApp)?.name ?: (o as? QuickCommand.ForceStop)?.app ?: said, options, o is QuickCommand.ForceStop, spoken)
            return true
        }
        val m = log.choice ?: return false
        val picked = Hearing.pick(said, m.choices, HowSaid.now)
        val none = picked == null && (YesNo.of(said) == false || NONE.matches(said.trim().lowercase().trimEnd('.', '!')))
        if (picked != null || none) log.add(ChatLog.Who.USER, said)
        log.pick(m, picked)
        if (none) reply("OK, tell me again what to open.", spoken)
        return picked != null || none
    }

    /** The order was written down twice, in two ways ([Hearing.torn]): the words that come next are to be asked about. */
    fun doubt(said: String, options: List<String>) { doubt = said to options }
    private var doubt: Pair<String, List<String>>? = null

    // ---- instant commands ----------------------------------------------------------------------------

    private fun quick(cmd: QuickCommand, said: String, spoken: Boolean, addUser: Boolean = true) {
        if (addUser) log.add(ChatLog.Who.USER, said)
        if (cmd == QuickCommand.Stop) { halted("", spoken); return }
        if (unclear(cmd, spoken)) return
        if (cmd is QuickCommand.Scroll) { scroll(cmd.motion, spoken); return }
        log.state = ChatLog.State.THINKING
        scope.launch {
            val out = withContext(Dispatchers.IO) { runCatching { quickHands.run(cmd) }.getOrElse { QuickHands.Outcome.Done("I could not do it: ${it.message}") } }
            log.state = ChatLog.State.IDLE
            when (out) {
                is QuickHands.Outcome.Done -> reply("⚡ ${out.say}", spoken)
                is QuickHands.Outcome.Agent -> if (Privileged.ready()) agent(said, spoken) else reply("This needs TUC on in Accessibility, or Shizuku.", spoken)
                is QuickHands.Outcome.Confirm -> {
                    if (spoken) voice.say(out.question)
                    log.ask("⚠ ${out.question}") { yes ->
                        if (!yes) { reply("OK, I did not do it.", spoken); return@ask }
                        scope.launch { reply("⚡ " + withContext(Dispatchers.IO) { runCatching { out.go() }.getOrElse { "I could not do it: ${it.message}" } }, spoken) }
                    }
                }
            }
        }
    }

    /** Through Shizuku or root: the page of the app behind the chat. */
    private fun scroll(m: Motion, spoken: Boolean) {
        lastMotion = m
        if (app.scroller.motion?.far == Motion.Far.KEEP && m.far == Motion.Far.KEEP && m.until.isBlank() && app.scroller.turn(m)) { reply("⚡ Now ${m.doing()}.", spoken = false); return }
        app.scroller.stop()
        log.close()
        log.state = ChatLog.State.ACTING
        if (m.far != Motion.Far.PAGE && m.far != Motion.Far.LITTLE) AgentNotice.show(app, m.doing())
        scope.launch {
            val end = withContext(Dispatchers.IO) { Thread.sleep(700); app.scroller.go(m) }
            if (app.scroller.motion != null || end == Scroller.Ended.Stopped) return@launch // told by whoever ended it
            AgentNotice.hide(app)
            log.state = ChatLog.State.IDLE
            val say = Scroller.tell(m, end)
            log.add(ChatLog.Who.TUC, "⚡ " + say.ifBlank { "Scrolled ${m.direction.name.lowercase()}." })
            if (say.isNotBlank() && spoken) voice.say(say)
        }
    }

    // ---- the agent through Shizuku or root -------------------------------------------------------------

    private fun agent(goal: String, spoken: Boolean) {
        val earlier = log.soFar()
        agentCancel?.set(true)
        app.scroller.stop()
        val cancel = AtomicBoolean(false).also { agentCancel = it }
        val via = Privileged.via().label
        val reply = log.add(ChatLog.Who.TUC, "⟳ Working through $via…")
        log.state = ChatLog.State.ACTING
        AgentNotice.show(app, goal)
        if (spoken) voice.say("On it.")
        log.close() // step aside: the agent works on the app behind
        scope.launch {
            val phone = ShellPhone(app, ask = { _, reason -> confirm(reason, cancel) }, progress = { e -> scope.launch { progress(e, cancel) } })
            val r = withContext(Dispatchers.IO) {
                Thread.sleep(700) // the chat steps aside first: the agent must see the app behind it
                runCatching { AgentLoop(app.client(), phone, app.answerLanguage, app.settings.agentMaxSteps).run(goal, earlier.past(goal, Window.LOOK)) { cancel.get() } }
                    .getOrElse { AgentResult(false, LlmErrors.friendly(it, app.settings.brain.model), 0) }
            }
            if (agentCancel !== cancel) return@launch // stopped or replaced: already reported
            agentCancel = null
            AgentNotice.hide(app)
            log.state = ChatLog.State.IDLE
            val icon = when { r.ok -> "✓"; r.needsUser -> "?"; else -> "⚠" }
            reply.text = "$icon ${r.message}"
            if (r.needsUser) bringChat()
            if (spoken || app.settings.speak) voice.say(r.message)
        }
    }

    private fun progress(e: AgentEvent, cancel: AtomicBoolean) {
        if (cancel.get()) return
        when (e) {
            is AgentEvent.Step -> {
                val line = e.step.say.ifBlank { AgentLoop.describe(e.step.action, e.frame) }
                log.add(ChatLog.Who.SYSTEM, "${e.n} ▸ $line")
                AgentNotice.step(app, e.n, line)
            }
            is AgentEvent.Blocked -> log.add(ChatLog.Who.SYSTEM, "⛔ ${e.reason}")
            is AgentEvent.Retry -> Unit
        }
    }

    /** Asked from the agent's thread: the chat comes up with YES / NO, then steps aside again. */
    private fun confirm(reason: String, cancel: AtomicBoolean): Boolean {
        val latch = CountDownLatch(1)
        var yes = false
        scope.launch {
            log.ask("⚠ Confirm: $reason") { yes = it; latch.countDown() }
            bringChat()
        }
        while (!latch.await(500, TimeUnit.MILLISECONDS)) if (cancel.get()) return false
        if (yes) { log.close(); Thread.sleep(700) }
        return yes && !cancel.get()
    }

    /** The chat screen to the front, from the background: the shell may start it when the app may not. */
    private fun bringChat() {
        if (log.open()) return // over the app, in the chat head's panel
        Thread { Privileged.tryRun(ShellCommands.start("${app.packageName}/${ChatActivity::class.java.name}")) }.start()
    }

    /** The STOP buttons: ends everything TUC is doing, wherever it does it. */
    fun stop() {
        stopOwn()
        TucAccessibilityService.instance?.stopAgent()
    }

    /** What this class is doing itself (without Accessibility). Returns what it was, or "". */
    private fun stopOwn(): String {
        val was = if (TucAccessibilityService.instance == null) doing() else ""
        stopPictures()
        quiet()
        if (TucAccessibilityService.instance == null) app.scroller.stop()
        val c = agentCancel
        if (c != null) {
            c.set(true); agentCancel = null
            log.add(ChatLog.Who.SYSTEM, "AGENT ▸ STOPPED BY YOU")
            log.messages.lastOrNull { it.who == ChatLog.Who.TUC && it.text.startsWith("⟳") }?.text = "Stopped."
        }
        if (was.isNotBlank()) { AgentNotice.hide(app); log.state = ChatLog.State.IDLE }
        return was
    }

    /** "Stop" was said: it is said to have stopped once it has. */
    private fun halted(said: String, spoken: Boolean) {
        if (said.isNotBlank()) log.add(ChatLog.Who.USER, said)
        val was = stopOwn()
        scope.launch {
            withTimeoutOrNull(3000) { while (app.scroller.moving) delay(30) }
            log.add(ChatLog.Who.TUC, if (was.isBlank()) "I was not doing anything." else "Stopped $was.")
            if (spoken) voice.say(if (was.isBlank()) "Nothing is running." else "Stopped.")
        }
    }

    val working: Boolean get() = agentCancel != null

    fun speak(text: String) = voice.say(text)

    companion object {
        /** Of his memory: how many things are listed in the chat, and how many said aloud. */
        const val TOLD = 30
        const val SPOKEN = 8
        /** The name ear reads 100 ms at a time; after this it has let go of the microphone. */
        private const val MIC_FREE_MS = 180L
        private val FIRST_STEP = Regex("(?m)^\\s*1[.)] ")
        private val NOWHERE = Rect(0f, 0f, 0f, 0f)
        private val NONE = Regex("(?:none|neither|none of them|none of these|wala|wala diyan|wala dyan|wala sa kanila|wala po|hindi iyan|hindi yan|hindi iyon)(?: po)?")
        private val SETTING_WORDS = Regex("\\b(wi-?fi|bluetooth|data|hotspot|airplane|display|sound|tunog|battery|baterya|storage|location|notification|settings?|dark mode|nfc|brightness|liwanag|volume|vpn|password|security|wallpaper|font)\\b")
    }
}

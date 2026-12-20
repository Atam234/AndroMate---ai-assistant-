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
import com.tuc6.app.live.AudioIO
import com.tuc6.app.live.GeminiLive
import com.tuc6.app.overlay.Bubble
import com.tuc6.app.overlay.ChatPanel
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.MarkView
import com.tuc6.app.tuc
import com.tuc6.app.util.Images
import com.tuc6.app.vision.OnDeviceEyes
import com.tuc6.app.voice.Voice
import com.tuc6.core.lesson.LessonRunner
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.vision.FramePacer
import com.tuc6.core.vision.ImageBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TUC on top of every app: a small orb at the screen edge. Tap it to chat by typing, long-press it
 * to ask by voice. Answers appear in the chat and as HUD marks over the app you are in.
 * TUC points; it never taps for you.
 */
class TucAccessibilityService : AccessibilityService(), ChatPanel.Actions {

    /** A screen look: the frame the model sees, its scale from screen pixels, and the bitmap for hashing. */
    class Captured(val frame: Frame, val k: Float, val bitmap: Bitmap)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private lateinit var root: FrameLayout
    private lateinit var marks: MarkView
    private lateinit var caption: TextView
    private lateinit var bubble: Bubble
    private lateinit var chat: ChatPanel
    private lateinit var voice: Voice
    private val eyes by lazy { OnDeviceEyes(streamMode = false) }
    private var job: Job? = null
    private var last: Captured? = null
    /** The chat so far, for follow-up questions. */
    private val history = mutableListOf<Pair<String, String>>()
    /** Every answer's marks, so tapping it in the chat points again. */
    private val answers = mutableListOf<Pair<List<PlacedMark>, Captured>>()
    private var lesson: LessonRunner? = null
    private var refreshJob: Job? = null
    private var lastRefresh = 0L
    private var live: GeminiLive? = null
    private var liveMsg: TextView? = null
    private var audio: AudioIO? = null
    private var liveLoop: Job? = null

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WindowManager::class.java)
        voice = Voice(this)
        addOverlay()
        chat = ChatPanel(this, wm, this)
        bubble = Bubble(this, wm, onTap = ::toggleChat, onLongPress = ::askByVoice).also { it.attach() }
        status("TUC ▸ ONLINE", "Pindutin ang maliit na TUC para mag-chat. I-hold para magsalita.")
    }

    override fun onDestroy() {
        instance = null
        stopLive()
        scope.cancel()
        voice.release()
        chat.close(); bubble.detach()
        runCatching { wm.removeView(root) }
        super.onDestroy()
    }

    override fun onInterrupt() { voice.stop() }

    // ---- chat --------------------------------------------------------------------------------------

    private fun toggleChat() {
        if (chat.isOpen) { chat.close(); return }
        bubble.unread = false
        caption.visibility = View.GONE
        chat.open()
    }

    override fun onSend(text: String, teach: Boolean) {
        val word = text.lowercase().trim().trimEnd('.', '!')
        if (lesson != null && word in SKIP) { chat.add(ChatPanel.Who.USER, text); chat.close(); nextStep(); return }
        if (lesson != null && word in STOP) { lesson = null; marks.clear(); chat.add(ChatPanel.Who.USER, text); chat.add(ChatPanel.Who.SYSTEM, "ARALIN ▸ TINIGIL"); return }
        if (teach) teach(text) else ask(text)
    }

    /** Opens the chat from the app's own screen. */
    fun openChat() { if (!chat.isOpen) toggleChat() }
    override fun onMic() { chat.close(); askByVoice() }
    override fun onLive() = toggleLive()
    override fun onMinimize() = chat.close()

    override fun onReplay(index: Int) {
        val (list, cap) = answers.getOrNull(index) ?: return
        chat.close()
        show(list, cap)
    }

    // ---- asking --------------------------------------------------------------------------------------

    /** [spoken]: the question came by voice, so the answer is read aloud too. */
    fun ask(question: String, spoken: Boolean = false) {
        job?.cancel()
        chat.add(ChatPanel.Who.USER, question)
        val reply = chat.add(ChatPanel.Who.TUC, "⟳ Sinusuri ang screen…")
        chat.close()
        job = scope.launch {
            bubble.state = Bubble.State.THINKING
            try {
                val cap = runCatching { capture(hide = true, live = false) }.getOrElse { fail(reply, "Hindi ko makita ang screen: ${it.message}"); return@launch }
                last = cap
                val brain = tuc.brain()
                brain.quickPoint(question, cap.frame)?.let { show(it.marks, cap) }
                val result = withContext(Dispatchers.IO) { runCatching { brain.ask(question, cap.frame, history.toList()) } }
                result.onSuccess { a ->
                    val text = a.speech.ifBlank { if (a.marks.isNotEmpty()) "Ito po." else "Wala akong nakitang sagot dito." }
                    if (a.marks.isNotEmpty()) show(a.marks, cap)
                    history += question to text
                    reply.text = if (a.marks.isNotEmpty()) "$text\n\n↗ i-tap para ituro ulit" else text
                    if (a.marks.isNotEmpty()) { answers += a.marks to cap; chat.setReplay(reply, answers.lastIndex) }
                    status("TUC ▸ ${if (a.marks.isEmpty()) "SAGOT" else "${a.marks.size} TARGET"}", text)
                    bubble.unread = true
                    if (spoken || tuc.settings.speak) voice.say(a.speech)
                }.onFailure { fail(reply, "May problema sa AI: ${it.message}") }
            } finally {
                bubble.state = if (live != null) Bubble.State.LIVE else Bubble.State.IDLE
            }
        }
    }

    private fun fail(reply: TextView, msg: String) {
        reply.text = "⚠ $msg"
        status("TUC ▸ ERROR", msg)
        bubble.unread = true
    }

    fun askByVoice() {
        bubble.state = Bubble.State.LISTENING
        status("TUC ▸ NAKIKINIG", "Magsalita na…")
        voice.listen(
            onPartial = { status("TUC ▸ NAKIKINIG", "… $it") },
            onError = { bubble.state = Bubble.State.IDLE; status("TUC ▸ ERROR", it) },
        ) { bubble.state = Bubble.State.IDLE; ask(it, spoken = true) }
    }

    // ---- lessons (TutorialOverlay): steps that complete themselves --------------------------

    fun teach(goal: String) {
        job?.cancel()
        chat.add(ChatPanel.Who.USER, "Turuan mo ako: $goal")
        val reply = chat.add(ChatPanel.Who.TUC, "⟳ Gumagawa ng aralin…")
        chat.close()
        job = scope.launch {
            bubble.state = Bubble.State.THINKING
            try {
                val cap = runCatching { capture(hide = true, live = false) }.getOrElse { fail(reply, "Hindi ko makita ang screen: ${it.message}"); return@launch }
                last = cap
                val raw = withContext(Dispatchers.IO) { runCatching { tuc.brain().raw(LessonRunner.prompt(goal), cap.frame) } }
                val runner = raw.mapCatching { LessonRunner(LessonRunner.parse(it)) }.getOrElse { fail(reply, "Hindi ko nagawa ang aralin: ${it.message}"); return@launch }
                lesson = runner
                reply.text = "📘 ${runner.lesson.title}: ${runner.lesson.steps.size} hakbang. Sundan ang mga marka; kusang lilipat sa susunod. I-type ang \"next\" para lumaktaw o \"stop\" para tumigil."
                runner.begin(Images.hash(cap.bitmap))
                showStep(cap)
            } finally {
                bubble.state = Bubble.State.IDLE
            }
        }
    }

    fun nextStep() { lesson?.next(last?.let { Images.hash(it.bitmap) }); refresh(0) }

    private fun showStep(cap: Captured) {
        val r = lesson ?: return
        val step = r.step
        if (step == null) {
            lesson = null; marks.clear()
            chat.add(ChatPanel.Who.TUC, "✓ Tapos na ang aralin! Kaya mo na ito sa susunod.")
            status("TUC ▸ TAPOS", "Tapos na ang aralin! Kaya mo na ito sa susunod.")
            if (tuc.settings.speak) voice.say("Tapos na. Kaya mo na ito sa susunod.")
            return
        }
        val head = "HAKBANG ${r.index + 1}/${r.lesson.steps.size}"
        val target = r.target(cap.frame)
        if (target != null) show(listOf(PlacedMark(MarkShape.parse(step.shape) ?: MarkShape.ARROW, target, step.title, Certainty.CONFIRMED)), cap, forever = true)
        else marks.clear()
        val why = if (step.why.isNotBlank()) "\nBakit: ${step.why}" else ""
        val missing = if (target == null) "\n(Hindi ko pa makita ang \"${step.target}\". Mag-scroll o bumalik.)" else ""
        status("TUC ▸ $head", "${step.title}$why$missing")
        chat.add(ChatPanel.Who.SYSTEM, "$head ▸ ${step.title}")
        if (tuc.settings.speak) voice.say("${step.title}. ${step.why}")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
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
        if (live != null) { stopLive(); chat.add(ChatPanel.Who.SYSTEM, "LIVE ▸ OFF"); return }
        val key = tuc.settings.geminiLiveKey
        if (key.isBlank()) { chat.add(ChatPanel.Who.SYSTEM, "Ilagay muna ang Gemini API key (Live) sa TUC6.0 app ▸ Advanced."); return }
        chat.close()
        val io = AudioIO().also { audio = it }
        val session = GeminiLive(key, tuc.settings.geminiLiveModel, LIVE_SYSTEM, object : GeminiLive.Listener {
            override fun onReady() { scope.launch { status("TUC ▸ LIVE", "Live na. Magsalita ka lang; ituturo ko sa screen."); chat.add(ChatPanel.Who.SYSTEM, "LIVE ▸ ON") } }
            override fun onAudio(pcm: ByteArray) = io.play(pcm)
            override fun onInterrupted() { io.flushPlayback(); scope.launch { liveMsg = null } }
            override fun onTranscript(text: String) {
                scope.launch {
                    val tv = liveMsg ?: chat.add(ChatPanel.Who.TUC, "").also { liveMsg = it }
                    tv.append(text)
                    status("TUC ▸ LIVE", tv.text.toString().takeLast(160))
                }
            }
            override fun onPointAt(description: String, shape: String): String { scope.launch { liveMsg = null }; return pointLive(description, shape) }
            override fun onClosed(reason: String) { scope.launch { stopLive(); chat.add(ChatPanel.Who.SYSTEM, "LIVE ▸ ENDED: $reason") } }
        })
        live = session
        bubble.state = Bubble.State.LIVE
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
        if (::bubble.isInitialized) bubble.state = Bubble.State.IDLE
        if (::chat.isInitialized) chat.setLive(false)
    }

    // ---- seeing ------------------------------------------------------------------------------

    private suspend fun capture(hide: Boolean, live: Boolean): Captured {
        if (hide) { chat.close(); root.visibility = View.INVISIBLE; bubble.hide(); delay(120) }
        val shot = try { ScreenEyes.screenshot(this) } finally { root.visibility = View.VISIBLE; bubble.show() }
        val (nodes, pkg) = ScreenEyes.elements(this)
        return withContext(Dispatchers.Default) {
            val (fw, fh) = ImageBudget.sizeFor(tuc.settings.brain.kind, shot.width, shot.height, live)
            val k = fw / shot.width.toFloat()
            val small = Images.scaled(shot, fw, fh)
            val scaled = nodes.map { it.copy(bounds = it.bounds.scale(k)) }
            // Apps that draw their own UI (games, Flutter, web canvases) expose few labels: read the pixels.
            val ocr = if (live && scaled.size > 8) emptyList() else runCatching { eyes.read(small, 1000) }.getOrDefault(emptyList())
            val frame = Frame(FrameSource.SCREEN, fw, fh, Images.jpeg(small, if (live) 60 else 82), scaled + ocr, pkg)
            Captured(frame, k, small)
        }
    }

    private fun show(list: List<PlacedMark>, cap: Captured, forever: Boolean = false) {
        val loc = IntArray(2).also { root.getLocationOnScreen(it) }
        marks.lifetimeMs = if (forever) 10 * 60_000L else tuc.settings.markSeconds * 1000L
        marks.show(list, MarkView.Mapping(1f / cap.k, -loc[0].toFloat(), -loc[1].toFloat()))
    }

    /** The HUD caption at the bottom of the screen: a readout line and the message. */
    private fun status(head: String, s: String) {
        if (::chat.isInitialized && chat.isOpen) { chat.setStatus(head); return }
        caption.text = "$head\n$s"
        caption.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
        caption.removeCallbacks(hideCaption)
        caption.postDelayed(hideCaption, (tuc.settings.markSeconds * 1000L).coerceAtLeast(8000))
    }

    private val hideCaption = Runnable { if (lesson == null && live == null) caption.visibility = View.GONE }

    private fun addOverlay() {
        root = FrameLayout(this)
        marks = MarkView(this)
        root.addView(marks, FrameLayout.LayoutParams(-1, -1))
        caption = Hud.label(TextView(this), sizeSp = 14f).apply {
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

    companion object {
        @Volatile var instance: TucAccessibilityService? = null
            private set

        private val SKIP = setOf("next", "susunod", "laktaw", "skip", "sunod")
        private val STOP = setOf("stop", "tigil", "itigil", "cancel", "tama na")

        private const val LIVE_SYSTEM = "You are TUC, a friendly guide who can see the user's phone screen and point at things on it. " +
            "Speak briefly, like a friend beside them, in the language they use (often Filipino/Tagalog or Taglish). " +
            "Whenever you tell them where something is, call point_at with a clear description of it so an arrow appears on their screen. " +
            "You never tap for them; you show where and explain why."
    }
}

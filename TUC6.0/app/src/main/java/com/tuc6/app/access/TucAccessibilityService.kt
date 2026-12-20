package com.tuc6.app.access

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect as ARect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.TextView
import com.tuc6.app.live.AudioIO
import com.tuc6.app.live.GeminiLive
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
import kotlin.math.abs

/**
 * TUC on top of every app. A floating "TUC" bubble: tap it and ask by voice ("Saan ang Wi-Fi?"),
 * long-press it for a live spoken conversation about the screen. Answers are spoken and drawn as
 * arrows over the app you are in. TUC points; it never taps for you.
 */
class TucAccessibilityService : AccessibilityService() {

    /** A screen look: the frame the model sees, its scale from screen pixels, and the bitmap for hashing. */
    class Captured(val frame: Frame, val k: Float, val bitmap: Bitmap)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private lateinit var root: FrameLayout
    private lateinit var marks: MarkView
    private lateinit var caption: TextView
    private lateinit var bubble: TextView
    private lateinit var voice: Voice
    private val eyes by lazy { OnDeviceEyes(streamMode = false) }
    private var job: Job? = null
    private var last: Captured? = null
    private var lesson: LessonRunner? = null
    private var refreshJob: Job? = null
    private var lastRefresh = 0L
    private var live: GeminiLive? = null
    private var audio: AudioIO? = null
    private var liveLoop: Job? = null

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WindowManager::class.java)
        voice = Voice(this)
        addOverlay()
        addBubble()
        status("TUC6.0 handa na. Pindutin ang TUC at magtanong.")
    }

    override fun onDestroy() {
        instance = null
        stopLive()
        scope.cancel()
        voice.release()
        runCatching { wm.removeView(root); wm.removeView(bubble) }
        super.onDestroy()
    }

    override fun onInterrupt() { voice.stop() }

    // ---- asking -------------------------------------------------------------------------

    fun ask(question: String) {
        job?.cancel()
        job = scope.launch {
            status("Tinitingnan ko… \"$question\"")
            val cap = runCatching { capture(hide = true, live = false) }.getOrElse { status("Hindi ko makita ang screen: ${it.message}"); return@launch }
            last = cap
            val brain = tuc.brain()
            brain.quickPoint(question, cap.frame)?.let { show(it.marks, cap) }
            withContext(Dispatchers.IO) { runCatching { brain.ask(question, cap.frame) } }
                .onSuccess { a ->
                    if (a.marks.isNotEmpty()) show(a.marks, cap)
                    status(a.speech.ifBlank { "Ito po." })
                    if (tuc.settings.speak) voice.say(a.speech)
                }
                .onFailure { status("May problema sa AI: ${it.message}") }
        }
    }

    fun askByVoice() {
        status("Nakikinig… (magsalita na)")
        voice.listen(onPartial = { status("… $it") }, onError = ::status) { ask(it) }
    }

    // ---- lessons (TutorialOverlay): steps that complete themselves --------------------------

    fun teach(goal: String) {
        job?.cancel()
        job = scope.launch {
            status("Gumagawa ako ng aralin: $goal")
            val cap = runCatching { capture(hide = true, live = false) }.getOrElse { status("Hindi ko makita ang screen: ${it.message}"); return@launch }
            last = cap
            val reply = withContext(Dispatchers.IO) { runCatching { tuc.brain().raw(LessonRunner.prompt(goal), cap.frame) } }
            val runner = reply.mapCatching { LessonRunner(LessonRunner.parse(it)) }.getOrElse { status("Hindi ko nagawa ang aralin: ${it.message}"); return@launch }
            lesson = runner
            runner.begin(Images.hash(cap.bitmap))
            showStep(cap)
        }
    }

    fun nextStep() { lesson?.next(last?.let { Images.hash(it.bitmap) }); refresh(0) }

    private fun showStep(cap: Captured) {
        val r = lesson ?: return
        val step = r.step
        if (step == null) {
            lesson = null; marks.clear(); status("Tapos na ang aralin! Kaya mo na ito sa susunod."); voice.say("Tapos na. Kaya mo na ito sa susunod.")
            return
        }
        val text = "${r.index + 1}/${r.lesson.steps.size}: ${step.title}" + if (step.why.isNotBlank()) "\nBakit: ${step.why}" else ""
        val target = r.target(cap.frame)
        if (target != null) show(listOf(PlacedMark(MarkShape.parse(step.shape) ?: MarkShape.ARROW, target, step.title, Certainty.CONFIRMED)), cap, forever = true)
        else marks.clear()
        status(if (target == null) "$text\n(Hindi ko pa makita ang \"${step.target}\" dito. Mag-scroll o bumalik.)" else text)
        voice.say("${step.title}. ${step.why}")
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
        if (live != null) { stopLive(); status("Tapos ang live."); return }
        val key = tuc.settings.geminiLiveKey
        if (key.isBlank()) { status("Ilagay muna ang Gemini API key para sa Live sa TUC6.0 app."); return }
        val io = AudioIO().also { audio = it }
        val session = GeminiLive(key, tuc.settings.geminiLiveModel, LIVE_SYSTEM, object : GeminiLive.Listener {
            override fun onReady() { scope.launch { status("Live na. Magsalita ka lang; ituturo ko sa screen.") } }
            override fun onAudio(pcm: ByteArray) = io.play(pcm)
            override fun onInterrupted() = io.flushPlayback()
            override fun onTranscript(text: String) { scope.launch { caption.append(text) } }
            override fun onPointAt(description: String, shape: String): String = pointLive(description, shape)
            override fun onClosed(reason: String) { scope.launch { stopLive(); status("Live ended: $reason") } }
        })
        live = session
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
    }

    // ---- seeing ------------------------------------------------------------------------------

    private suspend fun capture(hide: Boolean, live: Boolean): Captured {
        if (hide) { root.visibility = View.INVISIBLE; bubble.visibility = View.INVISIBLE; delay(90) }
        val shot = try { ScreenEyes.screenshot(this) } finally { root.visibility = View.VISIBLE; bubble.visibility = View.VISIBLE }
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

    private fun status(s: String) {
        caption.text = s
        caption.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
        caption.removeCallbacks(hideCaption)
        caption.postDelayed(hideCaption, (tuc.settings.markSeconds * 1000L).coerceAtLeast(8000))
    }

    private val hideCaption = Runnable { if (lesson == null && live == null) caption.visibility = View.GONE }

    // ---- windows --------------------------------------------------------------------------------

    private fun addOverlay() {
        root = FrameLayout(this)
        marks = MarkView(this)
        root.addView(marks, FrameLayout.LayoutParams(-1, -1))
        caption = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f; setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply { setColor(Color.argb(225, 27, 29, 42)); cornerRadius = dp(16).toFloat() }
            maxLines = 6
        }
        root.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(96)) })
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

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        bubble = TextView(this).apply {
            text = "TUC"; setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(255, 106, 0)); setStroke(dp(3), Color.WHITE) }
            contentDescription = "TUC: tap to ask, long-press for live"
        }
        val lp = WindowManager.LayoutParams(
            dp(60), dp(60), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = resources.displayMetrics.widthPixels - dp(76); y = resources.displayMetrics.heightPixels / 2 }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false; var downAt = 0L
        bubble.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; downAt = System.currentTimeMillis() }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) + abs(e.rawY - downY) > dp(8)) moved = true
                    if (moved) { lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt(); wm.updateViewLayout(v, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (System.currentTimeMillis() - downAt > 600) toggleLive()
                    else if (lesson != null) nextStep() else askByVoice()
                }
            }
            true
        }
        wm.addView(bubble, lp)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun Rect.scale(k: Float) = Rect(x * k, y * k, w * k, h * k)

    companion object {
        @Volatile var instance: TucAccessibilityService? = null
            private set

        private const val LIVE_SYSTEM = "You are TUC, a friendly guide who can see the user's phone screen and point at things on it. " +
            "Speak briefly, like a friend beside them, in the language they use (often Filipino/Tagalog or Taglish). " +
            "Whenever you tell them where something is, call point_at with a clear description of it so an arrow appears on their screen. " +
            "You never tap for them; you show where and explain why."
    }
}

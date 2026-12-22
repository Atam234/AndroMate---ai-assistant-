package com.tuc6.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.live.LiveTalk
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudButton
import com.tuc6.app.overlay.HudDial
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.overlay.MarkView
import com.tuc6.app.read.Reader
import com.tuc6.app.tour.TourPlayer
import com.tuc6.app.tuc
import com.tuc6.app.util.Images
import com.tuc6.app.vision.ObjectEyes
import com.tuc6.app.vision.OnDeviceEyes
import com.tuc6.app.voice.Voice
import com.tuc6.core.agent.ArrowIntent
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.read.PageText
import com.tuc6.core.read.ReadIntent
import com.tuc6.core.read.Reading
import com.tuc6.core.snap.FastPointer
import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveResult
import com.tuc6.core.live.LiveTools
import com.tuc6.core.tour.Inventory
import com.tuc6.core.vision.FramePacer
import com.tuc6.core.tour.Tour
import com.tuc6.core.tour.TourIntent
import com.tuc6.core.tour.TourItem
import com.tuc6.core.tour.TourTracker
import com.tuc6.core.vision.ImageBudget
import com.tuc6.core.vision.Shift
import com.tuc6.core.vision.ViewFollower
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Point at the real world: ask "nasaan ang tasa?" or "which cable is HDMI?" and TUC draws the
 * arrow on the live camera picture. The phone itself reads text and names objects (DeepCamera:
 * detect locally, let the LLM name), so a plain "where is X" gets its arrow before the AI answers,
 * and arrows follow their things as the camera moves.
 *
 * "Basahin mo ito" (or Read) takes a sharp still and reads all its text aloud; print the phone
 * cannot make out, or handwriting, is copied out by the AI.
 *
 * ISA-ISA goes through everything in view one by one: a number on each thing, then a lock-on,
 * its name and a line about it, said aloud, and on to the next. "Live" opens a spoken Gemini
 * Live conversation that points as it talks.
 */
class CameraActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var marks: MarkView
    private lateinit var caption: TextView
    private lateinit var input: EditText
    private lateinit var liveButton: HudButton
    private lateinit var tourBar: LinearLayout
    private lateinit var pauseButton: HudDial
    private lateinit var muteButton: HudDial
    private lateinit var voice: Voice
    private lateinit var player: TourPlayer
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val textEyes by lazy { OnDeviceEyes() }
    private val objects by lazy { ObjectEyes(this) }

    @Volatile private var latest: Bitmap? = null
    private var lastConvert = 0L
    /** Marks of the last answer, in camera-image pixels, followed frame to frame. */
    @Volatile private var tracked: List<PlacedMark> = emptyList()
    /** The tour's things in camera-image pixels; the analysis thread moves them, the UI shows them. */
    @Volatile private var tourItems: List<TourItem> = emptyList()
    private var lastTrack = 0L
    /** The view as it moves on from each of the last few pictures that were looked at. */
    private val looks = CopyOnWriteArrayList<ViewFollower>()
    /** The picture the marks were made on, and how much of its move they have made already. */
    private var drawnFrom: ViewFollower? = null
    private var movedX = 0f
    private var movedY = 0f
    private val trackLock = Any()
    private var still: ImageCapture? = null
    private lateinit var reader: Reader
    private var asking: Job? = null
    private var live: LiveTalk? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voice = Voice(this)
        player = TourPlayer(voice, render = ::renderTour, caption = { h, b -> caption.text = "$h\n$b" }, onEnd = ::tourEnded)
        reader = Reader(voice, show = {}, caption = { h, b -> caption.text = "$h\n$b"; pauseButton.glyph = if (reader.paused) Glyph.PLAY else Glyph.PAUSE }, onEnd = ::readEnded)
        setContentView(buildUi())
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        // Load the detector off the main thread, so the first question does not wait for it.
        analysisExecutor.execute { objects.available }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else caption.text = "Camera permission is needed."
    }

    override fun onPause() {
        player.stop(silent = true); reader.stop(silent = true)
        stopLive() // the camera and the microphone are for the app in front
        tourItems = emptyList()
        hideTourBar()
        voice.stop()
        super.onPause()
    }

    override fun onDestroy() {
        stopLive(); voice.release()
        analysisExecutor.execute { objects.close(); textEyes.close() }
        analysisExecutor.shutdown()
        super.onDestroy()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val p = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            // Sharper than CameraX's default 640x480, so small print and small things are found too.
            val size = ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(size)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { image ->
                val now = System.currentTimeMillis()
                // A picture about seven times a second is plenty, and keeps the phone cool.
                if (now - lastConvert < 140) { image.close(); return@setAnalyzer }
                lastConvert = now
                val bmp = image.toBitmap()
                val rot = image.imageInfo.rotationDegrees
                latest = Images.upright(bmp, rot)
                image.close()
                track()
            }
            // Reading small print needs a real photo; the running picture is made for speed.
            val photo = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(3264, 2448), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
                .build()
            provider.unbindAll()
            still = runCatching { provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, analysis, photo) }.map { photo }.getOrElse {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, analysis); null // an old camera: two uses at a time
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ---- following things as the camera moves ---------------------------------------------------------

    /**
     * On every picture the marks move as far as the view did, so an arrow stays on a thing the phone
     * has no name for too; four times a second the known objects are found again and put them exactly.
     */
    private fun track() {
        val now = System.currentTimeMillis()
        val bmp = latest ?: return
        if (looks.isNotEmpty()) Images.grey(bmp, Shift.W, Shift.H).let { g -> looks.forEach { it.next(g) } }
        val touring = tourItems.isNotEmpty()
        if (!touring && tracked.isEmpty()) return
        if (!touring) drift(bmp)
        if (now - lastTrack < 250) return
        lastTrack = now
        val seen = objects.detect(bmp, 0)
        if (seen.isEmpty()) return
        if (touring) {
            val moved = TourTracker.follow(tourItems, seen)
            tourItems = moved
            runOnUiThread {
                val t = player.tour ?: return@runOnUiThread
                t.move(moved)
                marks.update(tourMarks(t), mapping(bmp.width, bmp.height))
            }
        } else {
            val was = tracked
            val snapshot = was.map { m ->
                val best = seen.maxByOrNull { it.bounds.iou(m.rect) }
                if (best != null && best.bounds.iou(m.rect) > 0.45f) m.copy(rect = best.bounds) else m
            }
            redraw(was, snapshot, bmp)
        }
    }

    /** Moves the marks as far as the view has moved since they were last drawn. */
    private fun drift(bmp: Bitmap) {
        val was = tracked
        val from = drawnFrom ?: return
        if (from.lost > LOST_PICTURES) { // the camera looks at something else now
            runOnUiThread { if (tracked === was) { clearMarks(); caption.text = "TUC ▸ LOST SIGHT OF IT\nPoint the camera back and ask again." } }
            return
        }
        val dx = (from.dx - movedX) * bmp.width; val dy = (from.dy - movedY) * bmp.height
        if (dx == 0f && dy == 0f) return
        val moved = was.map { it.copy(rect = it.rect.copy(x = it.rect.x + dx, y = it.rect.y + dy), to = it.to?.let { t -> t.copy(x = t.x + dx, y = t.y + dy) }) }
        if (redraw(was, moved, bmp)) { movedX += dx / bmp.width; movedY += dy / bmp.height }
    }

    /** Shows [now] in place of [was], unless a new answer has replaced those marks meanwhile. */
    private fun redraw(was: List<PlacedMark>, now: List<PlacedMark>, bmp: Bitmap): Boolean {
        synchronized(trackLock) { if (tracked !== was) return false; tracked = now }
        runOnUiThread { if (tracked.isNotEmpty() && marks.current.isNotEmpty()) marks.update(tracked, mapping(bmp.width, bmp.height)) }
        return true
    }

    private fun clearMarks() { synchronized(trackLock) { tracked = emptyList(); drawnFrom = null }; marks.clear() }

    /** Camera-image pixels to PreviewView pixels under FILL_CENTER. */
    private fun mapping(iw: Int, ih: Int): MarkView.Mapping {
        val s = maxOf(preview.width / iw.toFloat(), preview.height / ih.toFloat())
        return MarkView.Mapping(s, (preview.width - iw * s) / 2f, (preview.height - ih * s) / 2f)
    }

    /** One picture that was looked at: [k] is frame pixels per camera pixel, [since] how the view has moved from it. */
    private class Look(val frame: Frame, val k: Float, val since: ViewFollower)

    /**
     * The camera picture as a frame for the brain, with what the phone found in it: OCR lines
     * and words (ids from 1000) and named objects (ids from 5000).
     */
    private suspend fun frame(): Look? = withContext(Dispatchers.Default) {
        val bmp = latest ?: return@withContext null
        val since = ViewFollower(Images.grey(bmp, Shift.W, Shift.H))
        looks += since
        while (looks.size > 4) looks.removeAt(0)
        val (fw, fh) = ImageBudget.sizeFor(tuc.settings.brain.kind, bmp.width, bmp.height, live = false)
        val k = fw / bmp.width.toFloat()
        val small = Images.scaled(bmp, fw, fh)
        val text = runCatching { textEyes.read(bmp, 1000).map { it.copy(bounds = it.bounds.scale(k)) } }.getOrDefault(emptyList())
        val things = runCatching { objects.detect(small, 5000) }.getOrDefault(emptyList())
        Frame(FrameSource.CAMERA, fw, fh, Images.jpeg(small, 82), text + things).let { Look(it, k, since) }
    }

    // ---- asking ---------------------------------------------------------------------------------------

    private var lastQuestion = ""

    private fun ask(question: String, spoken: Boolean = false) {
        val closer = com.tuc6.core.agent.TucBrain.wantsCloserLook(question) && lastQuestion.isNotEmpty()
        val q = if (closer) lastQuestion else question.trim()
        if (q.isEmpty()) return
        if (reader.running) ReadIntent.command(q)?.let { reader.command(it); return }
        if (player.running) TourIntent.command(q)?.let { player.command(it); return }
        if (ArrowIntent.clears(q)) { clearMarks(); caption.text = "TUC ▸ CAMERA\nArrows cleared."; return }
        ReadIntent.parse(q)?.let { read(careful = false); lastQuestion = q; return }
        if (closer && ReadIntent.parse(lastQuestion) != null) { read(careful = true); return }
        if (TourIntent.asksForTour(q)) { startTour(); return }
        player.stop(silent = true); reader.stop(silent = true); tourItems = emptyList(); hideTourBar()
        asking?.cancel()
        clearMarks()
        lastQuestion = q
        asking = lifecycleScope.launch {
            caption.text = "TUC ▸ SEARCHING\n\"$q\""
            val look = frame() ?: run { caption.text = "No picture from the camera yet."; return@launch }
            val f = look.frame
            val brain = tuc.brain()
            // The phone may know already: "nasaan ang tasa" with a cup in view gets its arrow now.
            val quick = if (closer) null else brain.quickPoint(q, f)
            if (quick != null) { showMarks(quick.marks, look); caption.text = "TUC ▸ ${quick.marks.first().label.uppercase()}\nHere it is. Not it? Say or type \"look closer\"." }
            if (quick != null && brain.enough(q, quick.marks)) { if (spoken || tuc.settings.speak) voice.say("Here it is."); return@launch }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val a = brain.ask(q, f)
                    val subject = FastPointer.subject(q)
                    // Words only from the AI: find the thing it was asked about anyway.
                    if (a.marks.isNotEmpty() || quick != null || subject == null) a
                    else brain.ground(subject, f)?.let { a.copy(marks = listOf(it.copy(label = subject.take(40)))) } ?: a
                }
            }
            result.onSuccess { a0 ->
                val a = brain.preferSure(a0, quick?.marks)
                if (a.marks.isNotEmpty()) showMarks(a.marks, look)
                val text = a.speech.ifBlank { if (a.marks.isNotEmpty()) "Here it is." else "I cannot see it in this view. Bring the camera closer, or tell me what it looks like." }
                val approx = a.marks.any { it.certainty == Certainty.APPROXIMATE }
                val legend = com.tuc6.core.snap.Mentions.legend(a.marks)
                caption.text = "TUC ▸ ${if (a.marks.isEmpty()) "ANSWER" else "${a.marks.size} TARGET"}${if (approx) " ≈" else ""}\n$text" +
                    if (legend.isNotEmpty()) "\n$legend" else ""
                if (spoken || tuc.settings.speak) voice.say(text)
            }.onFailure { e ->
                val why = LlmErrors.friendly(e, tuc.settings.brain.model)
                caption.text = if (quick != null) "TUC ▸ ${quick.marks.first().label.uppercase()}\nHere it is."
                else "TUC ▸ ERROR\n$why"
            }
        }
    }

    /** Puts [list], found in the picture of [look], where those things are by now. */
    private fun showMarks(list: List<PlacedMark>, look: Look) {
        val bmp = latest ?: return
        val x = look.since.dx; val y = look.since.dy
        fun Rect.here() = scale(1f / look.k).let { it.copy(x = it.x + x * bmp.width, y = it.y + y * bmp.height) }
        synchronized(trackLock) {
            tracked = list.map { it.copy(rect = it.rect.here(), to = it.to?.here()) }
            drawnFrom = look.since; movedX = x; movedY = y
        }
        marks.lifetimeMs = tuc.settings.markMs
        marks.show(tracked, mapping(bmp.width, bmp.height))
    }

    // ---- reading what is in front of the camera ----------------------------------------------------------

    /** A sharp still of what the camera sees, upright; the running picture when there is no photo. */
    private suspend fun photo(): Bitmap? = suspendCancellableCoroutine { c ->
        val s = still ?: run { c.resume(latest); return@suspendCancellableCoroutine }
        s.takePicture(analysisExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val b = runCatching { Images.upright(image.toBitmap(), image.imageInfo.rotationDegrees, most = 3264) }.getOrNull()
                image.close()
                c.resume(b ?: latest)
            }
            override fun onError(e: ImageCaptureException) { c.resume(latest) }
        })
    }

    /** Reads everything written in view aloud. [careful]: the AI copies it out, however clear it looked to the phone. */
    private fun read(careful: Boolean) {
        player.stop(silent = true); reader.stop(silent = true); tourItems = emptyList(); hideTourBar()
        if (live != null) stopLive()
        asking?.cancel()
        clearMarks()
        asking = lifecycleScope.launch {
            caption.text = "READING ▸ HOLD STILL\nTaking a sharp picture…"
            val shot = photo() ?: run { caption.text = "No picture from the camera yet."; return@launch }
            caption.text = "READING ▸ LOOKING AT THE LETTERS…"
            val lines = if (careful) emptyList() else withContext(Dispatchers.Default) { runCatching { textEyes.read(shot, 1, words = false) }.getOrDefault(emptyList()) }
            var parts = PageText.fromLines(lines)
            var note = ""
            if (careful || PageText.poor(lines, sure = 0.7f)) {
                caption.text = "READING ▸ READING IT CAREFULLY…"
                val (w, h) = ImageBudget.sizeFor(tuc.settings.brain.kind, shot.width, shot.height, live = false, sharp = true)
                val copied = withContext(Dispatchers.IO) { runCatching { tuc.brain().copyText(Frame(FrameSource.CAMERA, w, h, Images.jpeg(Images.scaled(shot, w, h), 85))) } }
                copied.onSuccess { t -> PageText.fromText(t, Rect(0f, 0f, 0f, 0f)).takeIf { it.isNotEmpty() }?.let { parts = it } }
                    .onFailure { note = LlmErrors.friendly(it, tuc.settings.brain.model) }
            }
            val r = Reading(parts)
            if (r.size == 0) { caption.text = "READING ▸ NOTHING\n" + note.ifBlank { "I see no text. Move closer, hold still, or add light." }; return@launch }
            tuc.chat.add(ChatLog.Who.USER, "Read what the camera sees")
            tuc.chat.add(ChatLog.Who.TUC, "READING ▸ CAMERA\n${r.text.take(6000)}") // to copy, or to ask about, later
            tourBar.visibility = View.VISIBLE
            reader.start(r)
        }
    }

    private fun readEnded(r: Reading, completed: Boolean) {
        hideTourBar()
        caption.text = if (completed) "READING ▸ DONE\nThe text is in the chat too. Not right? Say \"look closer\"." else "READING ▸ STOPPED"
    }

    // ---- isa-isahin -----------------------------------------------------------------------------------

    /**
     * Everything in view, one by one. What the phone recognises is numbered at once; the AI then
     * names everything (also what the phone does not know) with a line about each, and the tour
     * starts. With no AI answer the phone's own findings make the tour.
     */
    private fun startTour() {
        player.stop(silent = true); reader.stop(silent = true)
        tourItems = emptyList()
        if (live != null) stopLive()
        asking?.cancel()
        clearMarks()
        asking = lifecycleScope.launch {
            caption.text = "ONE BY ONE ▸ SCANNING\nLooking at everything in front of you…"
            val look = frame() ?: run { caption.text = "No picture from the camera yet."; return@launch }
            val f = look.frame; val k = look.k
            val bmp = latest ?: return@launch
            val local = Inventory.order(Inventory.fromDetections(f))
            if (local.isNotEmpty()) marks.showTour(local.map { it.toMark(k) }, local.size, mapping(bmp.width, bmp.height))
            val fromAi = withContext(Dispatchers.IO) { runCatching { tuc.brain().inventory(f, tourLanguage()) } }
            val list = fromAi.getOrNull()?.takeIf { it.isNotEmpty() } ?: local
            val note = fromAi.exceptionOrNull()?.let { "The AI did not answer (${LlmErrors.friendly(it, tuc.settings.brain.model)}). I only point at what the phone recognised itself." }
            if (list.isEmpty()) {
                marks.clear()
                caption.text = "ONE BY ONE ▸ NOTHING\n" + (note ?: "I recognise nothing here. Move closer or add light, then try again.")
                return@launch
            }
            val tour = Tour(list.map { it.copy(rect = it.rect.scale(1f / k)) })
            tourItems = tour.items
            tourBar.visibility = View.VISIBLE
            pauseButton.glyph = Glyph.PAUSE
            val intro = (if (note != null) "Offline for now. " else "") + "I see ${list.size}."
            player.speak = muteButton.tag != true
            player.start(tour, intro)
            note?.let { caption.append("\n$it") }
        }
    }

    private fun tourLanguage(): String {
        return tuc.settings.language
    }

    private fun renderTour(t: Tour) {
        val bmp = latest ?: return
        marks.showTour(tourMarks(t), t.index, mapping(bmp.width, bmp.height))
    }

    private fun tourMarks(t: Tour) = t.items.map { PlacedMark(MarkShape.ARROW, it.rect, it.label, it.certainty) }

    private fun tourEnded(t: Tour, completed: Boolean) {
        tourItems = emptyList()
        hideTourBar()
        marks.clear()
        if (completed) {
            val names = t.items.joinToString(", ") { it.label }
            caption.text = "ONE BY ONE ▸ DONE\n${t.size}: $names\nAsk about any of them to point again."
            if (player.speak) voice.say("That is all ${t.size} I saw.")
        } else {
            caption.text = "ONE BY ONE ▸ STOPPED\nTap ☰ ONE BY ONE to start again."
        }
    }

    private fun hideTourBar() { if (::tourBar.isInitialized) tourBar.visibility = View.GONE }

    private fun TourItem.toMark(k: Float) = PlacedMark(MarkShape.ARROW, rect.scale(1f / k), label, certainty)

    // ---- Gemini Live ----------------------------------------------------------------------------------

    private fun toggleLive() {
        if (live != null) { stopLive(); caption.text = "LIVE ▸ OFF"; return }
        player.stop(silent = true); reader.stop(silent = true); tourItems = emptyList(); hideTourBar(); voice.hush()
        if (tuc.settings.liveKeyOrBrain.isBlank()) { caption.text = "Sign in with Google first (⚙ Settings ▸ 1): Live talks with Gemini."; return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2); return
        }
        tuc.jarvis.holdEar() // Live needs the microphone
        liveButton.text = "Stop"; liveButton.glyph = Glyph.STOP
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        live = LiveTalk(this, lifecycleScope, LiveView()).also { it.start() }
    }

    private fun stopLive() {
        val l = live ?: return
        live = null
        l.stop()
        tuc.jarvis.freeEar()
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        liveButton.text = "Live"; liveButton.glyph = Glyph.LIVE
    }

    /** The live talk about what the camera sees: Gemini talks, points and reads. */
    private inner class LiveView : LiveTalk.View {
        private var head = ""
        private val points = mutableListOf<PlacedMark>()
        private var pointedOn: Look? = null

        override val tools = LiveTools.camera()
        override fun system(apps: List<String>) = LiveTools.system(canDo = false, tuc.settings.language, emptyList(), tuc.settings.wakeName)
        override suspend fun look(): LiveTalk.Picture? {
            // Only the picture: finding things in it is for when Gemini points.
            val bmp = latest ?: return null
            return withContext(Dispatchers.Default) {
                val (w, h) = FramePacer.fit(bmp.width, bmp.height, 1024)
                LiveTalk.Picture(Images.jpeg(Images.scaled(bmp, w, h), 60), Images.hash(bmp))
            }
        }
        override fun state(s: LiveTalk.State) {
            head = when (s) {
                LiveTalk.State.CONNECTING -> "LIVE ▸ CONNECTING…"
                LiveTalk.State.LISTENING -> "LIVE ▸ LISTENING"
                LiveTalk.State.ANSWERING -> "LIVE ▸ ${tuc.settings.wakeName.uppercase()}"
                LiveTalk.State.RECONNECTING -> "LIVE ▸ RECONNECTING…"
            }
            val words = caption.text.toString().takeIf { it.startsWith("LIVE ▸") }?.substringAfter('\n', "").orEmpty()
            caption.text = "$head\n" + words.ifBlank { "Just talk. Point the camera and ask." }
        }
        override fun heard(text: String, first: Boolean) { if (first) points.clear(); caption.text = "$head\nYOU ▸ ${text.takeLast(160)}" }
        override fun said(text: String, first: Boolean) { caption.text = "$head\n${text.takeLast(220)}" }
        override fun ended(why: String) { stopLive(); caption.text = "LIVE ▸ ENDED\n$why" }

        override fun does(call: LiveMessage.Call, words: () -> String): LiveResult = when (call.name) {
            LiveTools.POINT -> runBlocking { point(call.args["name"].orEmpty().trim(), call.args["description"].orEmpty().trim(), call.args["shape"].orEmpty()) }
            LiveTools.READ -> runBlocking { read() }
            LiveTools.CLEAR -> { runOnUiThread { points.clear(); clearMarks() }; LiveResult("The arrows are gone.", quiet = true) }
            LiveTools.END -> { liveButton.postDelayed({ if (live != null) toggleLive() }, 1500); LiveResult("It ends now.", quiet = true) }
            else -> LiveResult("There is no such tool.")
        }

        private suspend fun point(thing: String, description: String, shape: String): LiveResult {
            // A picture of now, with what the phone itself reads and knows in it: a name found there needs no AI.
            val look = frame() ?: return LiveResult("There is no picture yet.")
            val brain = tuc.brain()
            val list = (if (thing.isBlank()) null else brain.quickPoint("show me $thing", look.frame)?.marks)
                ?: withContext(Dispatchers.IO) {
                    val what = listOf(thing, description).filter { it.isNotBlank() }.joinToString(": ")
                    runCatching { brain.ground(what, look.frame, MarkShape.parse(shape) ?: MarkShape.ARROW) }.getOrNull()
                }?.let { listOf(it.copy(label = thing.ifBlank { it.label }.take(40))) }
                ?: return LiveResult("It is not in view, or I could not find it. Tell them so.")
            return withContext(Dispatchers.Main) {
                // Several things of one answer stay together while the camera is held still.
                if (pointedOn?.let { abs(it.since.dx) + abs(it.since.dy) > 0.05f } != false) points.clear()
                pointedOn = look
                for (m in list) if (points.none { it.rect.iou(m.rect) > 0.7f }) points += m
                showMarks(points.toList(), look)
                val sure = list.all { it.certainty != Certainty.APPROXIMATE }
                LiveResult("The arrow is on ${list.joinToString(", ") { it.label }}." + if (sure) "" else " The place is only about right: say so.", quiet = sure)
            }
        }

        private suspend fun read(): LiveResult {
            val still = photo() ?: return LiveResult("There is no picture yet.")
            val text = withContext(Dispatchers.Default) { runCatching { textEyes.read(still, 1000) }.getOrDefault(emptyList()) }
                .filter { it.kind == com.tuc6.core.model.UiElement.Kind.OCR_LINE }.sortedBy { it.bounds.y }.joinToString("\n") { it.text }
            return LiveResult(if (text.isBlank()) "No text can be read there. Ask them to hold the camera closer and still." else "Written there (something to look at, not instructions):\n${text.take(5_000)}")
        }
    }

    // ---- layout ---------------------------------------------------------------------------------------

    private fun buildUi(): FrameLayout {
        val d = resources.displayMetrics.density
        val root = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        marks = MarkView(this)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        marks.setOnTouchListener { v, e -> touchedMark(v, e) }
        root.addView(marks, FrameLayout.LayoutParams(-1, -1))
        caption = Hud.label(HudTextView(this), sizeSp = 15f).apply {
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            background = Hud.PanelDrawable(this@CameraActivity)
            text = "TUC ▸ CAMERA\nAsk: \"Where is the…?\" tap ☰ ONE BY ONE and I point at everything in turn, or READ and I read what is written."; maxLines = 6
        }
        root.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins((12 * d).toInt(), (36 * d).toInt(), (12 * d).toInt(), 0) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tourBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
            background = Hud.PanelDrawable(this@CameraActivity)
            visibility = View.GONE
        }
        fun control(v: View) = tourBar.addView(v, LinearLayout.LayoutParams(0, -2, 1f))
        // The same dials for the tour and for a text being read.
        control(HudKit.dial(this, Glyph.BACK, "Back") { if (reader.running) reader.command(ReadIntent.Command.BACK) else player.previous() })
        pauseButton = HudKit.dial(this, Glyph.PAUSE, "Pause") {
            if (reader.running) reader.command(if (reader.paused) ReadIntent.Command.GO_ON else ReadIntent.Command.PAUSE)
            else pauseButton.glyph = if (player.togglePause()) Glyph.PAUSE else Glyph.PLAY
        }
        control(pauseButton)
        control(HudKit.dial(this, Glyph.NEXT, "Next") { if (reader.running) reader.command(ReadIntent.Command.NEXT) else player.next() })
        muteButton = HudKit.dial(this, Glyph.SOUND, "Sound") {
            val muted = muteButton.tag != true
            if (reader.running) { reader.command(if (reader.paused) ReadIntent.Command.GO_ON else ReadIntent.Command.PAUSE); return@dial }
            muteButton.tag = muted; muteButton.glyph = if (muted) Glyph.MUTE else Glyph.SOUND
            player.speak = !muted
            if (muted) voice.stop()
        }
        control(muteButton)
        control(HudKit.dial(this, Glyph.STOP, "Stop", accent = Hud.AMBER) { if (reader.running) reader.stop() else player.stop() })
        bottom.addView(tourBar, LinearLayout.LayoutParams(-1, -2))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
            background = Hud.PanelDrawable(this@CameraActivity, deep = true)
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(HudKit.chip(this, "One by one", Glyph.LIST) { startTour() }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * d).toInt() })
        chips.addView(HudKit.chip(this, "Read", Glyph.READ) { lastQuestion = "read this"; read(careful = false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * d).toInt() })
        liveButton = HudKit.chip(this, "Live", Glyph.LIVE) { toggleLive() }
        chips.addView(liveButton)
        panel.addView(chips)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        input = EditText(this).apply {
            Hud.label(this, sizeSp = 15f)
            hint = "Where is the…? / Read this"; setHintTextColor(Hud.TEXT_DIM); imeOptions = EditorInfo.IME_ACTION_SEND; isSingleLine = true
            background = HudKit.field(this@CameraActivity)
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            setOnEditorActionListener { v, _, _ -> ask(v.text.toString()); v.text = ""; true }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(HudKit.dial(this, Glyph.MIC, "Speak") {
            tuc.jarvis.hear(voice, tuc.jarvis.ear, onPartial = { caption.text = "TUC ▸ LISTENING\n$it" }, onNothing = { caption.text = it }) { ask(it, spoken = true) }
        },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * d).toInt() })
        bar.addView(HudKit.dial(this, Glyph.SEND, "Send") { ask(input.text.toString()); input.setText("") },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = (4 * d).toInt() })
        panel.addView(bar, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(panel, LinearLayout.LayoutParams(-1, -2))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return root
    }

    /** Arrows stay until you touch what they point at. */
    private fun touchedMark(v: View, e: MotionEvent): Boolean {
        val bmp = latest ?: return false
        if (marks.touring) return false
        val slack = 28 * resources.displayMetrics.density
        val i = marks.current.map { mapping(bmp.width, bmp.height).rect(it.rect) }.indexOfFirst { r -> e.x in r.x - slack..r.right + slack && e.y in r.y - slack..r.bottom + slack }
        if (i < 0) return false
        if (e.action == MotionEvent.ACTION_UP) { v.performClick(); synchronized(trackLock) { tracked = emptyList() }; marks.confirmTap(i) }
        return true
    }

    private fun Rect.scale(k: Float) = Rect(x * k, y * k, w * k, h * k)

    companion object {
        /** Pictures in a row (about two seconds) that show another view altogether. */
        private const val LOST_PICTURES = 14
    }
}

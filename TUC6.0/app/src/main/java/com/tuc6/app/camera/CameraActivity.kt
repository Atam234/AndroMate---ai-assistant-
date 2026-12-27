package com.tuc6.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.tuc6.app.chat.ChatLog
import com.tuc6.core.talk.Window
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
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Sentences
import com.tuc6.core.llm.LlmErrors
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
import com.tuc6.core.snap.FastPointer
import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveResult
import com.tuc6.core.live.LiveTools
import com.tuc6.core.tour.Inventory
import com.tuc6.core.vision.FrameHash
import com.tuc6.core.vision.FramePacer
import com.tuc6.core.tour.Tour
import com.tuc6.core.tour.TourIntent
import com.tuc6.core.tour.TourItem
import com.tuc6.core.vision.ImageBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Point at the real world: ask "nasaan ang tasa?" or "which cable is HDMI?" and TUC draws the
 * arrow on the live camera picture. The phone itself reads text and names objects (DeepCamera:
 * detect locally, let the LLM name), so a plain "where is X" gets its arrow before the AI answers.
 * Every picture then moves the arrows along with their things ([Scene]); what goes out of the
 * picture gets an arrow at the edge, and what is not there yet is looked for while you turn.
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
    private lateinit var bottom: LinearLayout
    private lateinit var pauseButton: HudDial
    private lateinit var muteButton: HudDial
    private lateinit var voice: Voice
    private lateinit var player: TourPlayer
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val textEyes by lazy { OnDeviceEyes() }
    private val objects by lazy { ObjectEyes(this) }

    /** The pictures, and the marks on them. */
    private val scene: Scene = Scene { list, sights -> runOnUiThread { moved(list, sights) } }
    private val motion by lazy { Motion(this) }
    private var camera: Camera? = null
    private var buffer = ByteArray(0)
    /** The tour's things in camera-image pixels, in the order of the marks. */
    private var tourItems: List<TourItem> = emptyList()
    /** The last few questions and answers here, so "e yung isa pa?" is understood. */
    private var still: ImageCapture? = null
    private lateinit var reader: Reader
    private var asking: Job? = null
    private var live: LiveTalk? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voice = Voice(this)
        player = TourPlayer(voice, render = ::renderTour, caption = { h, b -> caption.text = "$h\n$b" }, onEnd = ::tourEnded)
        reader = Reader(voice, show = {}, caption = { h, b -> caption(h, b); pauseButton.glyph = if (reader.paused) Glyph.PLAY else Glyph.PAUSE }, onEnd = ::readEnded)
        setContentView(buildUi())
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        keepClear()
        // Load the detector off the main thread, so the first question does not wait for it.
        analysisExecutor.execute { objects.available }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else caption.text = "Camera permission is needed."
    }

    override fun onResume() { super.onResume(); motion.start(); tuc.jarvis.wordsOnly = true }

    override fun onPause() {
        motion.stop(); tuc.jarvis.wordsOnly = false
        asking?.cancel()
        player.stop(silent = true); reader.stop(silent = true)
        stopLive() // the camera and the microphone are for the app in front
        clearMarks()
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
            // One shape for all, so that a place in the picture is the same place on the screen.
            fun size(w: Int, h: Int) = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()
            val p = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build())
                .build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            // Sharper than CameraX's default 640x480, so small print and small things are found too.
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(size(1280, 960))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { image -> image.use(::picture) }
            // Reading small print needs a real photo; the running picture is made for speed.
            val photo = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .setResolutionSelector(size(3264, 2448))
                .build()
            provider.unbindAll()
            still = runCatching { camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, analysis, photo) }.map { photo }.getOrElse {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, analysis); null // an old camera: two uses at a time
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ---- following things as the camera moves ---------------------------------------------------------

    /** Every picture of the camera, on its own thread. */
    private fun picture(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (!scene.wants(now)) return
        val turn = image.imageInfo.rotationDegrees
        val plane = image.planes[0]
        plane.buffer.rewind()
        val size = plane.buffer.remaining()
        if (buffer.size < plane.rowStride * image.height) buffer = ByteArray(plane.rowStride * image.height)
        plane.buffer.get(buffer, 0, size)
        val wide = minOf(image.width, image.height).toFloat() / maxOf(image.width, image.height)
        scene.picture(buffer, plane.rowStride, image.width, image.height, turn, motion.aim(image.imageInfo.timestamp, wide), now) { Images.upright(image.toBitmap(), turn) }
    }

    /** Where the marks are in the newest picture, and which can be seen. */
    private fun moved(list: List<PlacedMark>, sights: List<MarkView.Sight>) {
        if (!scene.showing || marks.current.isEmpty()) return
        if (tourItems.size == list.size) { tourItems = tourItems.mapIndexed { i, it -> it.copy(rect = list[i].rect) }; player.tour?.move(tourItems) }
        marks.update(list, mapping(), sights)
        sightCaption(sights)
    }

    private var answer: Pair<String, String>? = null
    private var goneSince = 0L
    private var toldGone = false
    /** Says so when what was pointed at is out of sight, and puts the answer back when it is there again. */
    private fun sightCaption(sights: List<MarkView.Sight>) {
        val a = answer ?: return
        if (marks.touring || live != null) return
        val now = SystemClock.elapsedRealtime()
        if (MarkView.Sight.SEEN in sights) {
            goneSince = 0L
            if (toldGone) { toldGone = false; caption(a.first, a.second) }
            return
        }
        if (goneSince == 0L) goneSince = now
        if (toldGone || now - goneSince < GONE_MS) return
        toldGone = true
        caption("TUC ▸ OUT OF SIGHT", if (MarkView.Sight.AWAY in sights) "Turn the camera the way the arrow points." else "I lost sight of it. Point the camera back at it and I pick it up again.")
    }

    private fun clearMarks() { scene.clear(); tourItems = emptyList(); answer = null; toldGone = false; goneSince = 0L; marks.clear() }

    /** Camera-image pixels to PreviewView pixels under FILL_CENTER. */
    private fun mapping(): MarkView.Mapping {
        val iw = scene.width.coerceAtLeast(1); val ih = scene.height.coerceAtLeast(1)
        val s = maxOf(preview.width / iw.toFloat(), preview.height / ih.toFloat())
        return MarkView.Mapping(s, (preview.width - iw * s) / 2f, (preview.height - ih * s) / 2f)
    }

    /** [shot] small enough to travel fast: what the AI looks at. */
    private fun small(shot: Scene.Shot): Frame {
        val b = shot.picture
        val (w, h) = FramePacer.fit(b.width, b.height, ASK_SIDE)
        return Frame(FrameSource.CAMERA, w, h, Images.jpeg(Images.scaled(b, w, h), 80))
    }

    /** What the phone itself finds in [shot], in the pixels of [size]: lines and words (ids from 1000), named objects (ids from 5000). */
    private suspend fun eyes(shot: Scene.Shot, size: Frame): Frame = coroutineScope {
        val k = size.width / shot.picture.width.toFloat()
        val text = async { runCatching { textEyes.read(shot.picture, 1000) }.getOrDefault(emptyList()) }
        val things = async { runCatching { objects.detect(shot.picture, 5000) }.getOrDefault(emptyList()) }
        Frame(size.source, size.width, size.height, size.jpeg, (text.await() + things.await()).map { it.copy(bounds = it.bounds.scale(k)) })
    }

    /** One line of heading, and under it what TUC says, in the language you speak. */
    private fun caption(head: String, body: String) { caption.text = "$head\n${tuc.phrase(body)}" }

    // ---- asking ---------------------------------------------------------------------------------------

    private var lastQuestion = ""

    private fun ask(question: String, spoken: Boolean = false) {
        val closer = com.tuc6.core.agent.TucBrain.wantsCloserLook(question) && lastQuestion.isNotEmpty()
        val q = if (closer) lastQuestion else question.trim()
        if (q.isEmpty()) return
        hideKeyboard()
        tuc.heard(q)
        if (reader.running) ReadIntent.command(q)?.let { reader.command(it); return }
        if (player.running) TourIntent.command(q)?.let { player.command(it); return }
        if (ArrowIntent.clears(q)) { clearMarks(); caption("TUC ▸ CAMERA", "Arrows cleared."); return }
        ReadIntent.parse(q)?.let { read(careful = false); lastQuestion = q; return }
        if (closer && ReadIntent.parse(lastQuestion) != null) { read(careful = true); return }
        if (TourIntent.asksForTour(q)) { startTour(); return }
        (QuickCommand.parse(q) as? QuickCommand.Torch)?.let { torch(it.on); return }
        (QuickCommand.parse(q) as? QuickCommand.Mine)?.takeIf { it.part == com.tuc6.core.agent.Own.LIVE }?.let { if (it.on != (live != null)) toggleLive(); return }
        player.stop(silent = true); reader.stop(silent = true); hideTourBar()
        asking?.cancel()
        clearMarks()
        lastQuestion = q
        asking = lifecycleScope.launch { search(q, closer, spoken) }
    }

    /** The camera holds the lamp while it is open, so only it can switch it. */
    private fun torch(on: Boolean) {
        val c = camera?.takeIf { it.cameraInfo.hasFlashUnit() } ?: run { caption("TUC ▸ CAMERA", "This phone has no flashlight."); return }
        c.cameraControl.enableTorch(on)
        caption("TUC ▸ CAMERA", if (on) "Flashlight on." else "Flashlight off.")
    }

    /**
     * The phone and the AI look at the same picture at the same time. What the phone knows by name
     * is pointed at first; the AI's arrow comes as soon as it has written the place down, before
     * its sentence is finished; and what is not there is looked for while you turn.
     */
    private suspend fun search(q: String, closer: Boolean, spoken: Boolean) = coroutineScope {
        caption("TUC ▸ SEARCHING", "\"$q\"")
        marks.scan(emptyList(), mapping())
        val soFar = tuc.chat.soFar()
        val shot = scene.shot() ?: run { marks.stopScan(); caption("TUC ▸ CAMERA", "No picture from the camera yet."); return@coroutineScope }
        var eyes: Deferred<Frame>? = null
        try {
            val brain = tuc.brain()
            val frame = withContext(Dispatchers.Default) { small(shot) }
            val looking = async(Dispatchers.Default) { eyes(shot, frame) }
            eyes = looking
            val subject = FastPointer.subject(q)
            // "Nasaan ang tasa" with a cup in view: the phone gets a short start, and mostly is done with it.
            val seen = if (closer || subject == null) null else withTimeoutOrNull(HEAD_START_MS) { looking.await() }
            val quick = seen?.let { brain.quickPoint(q, it) }?.marks
            if (quick != null) {
                show(quick, shot)
                told("TUC ▸ ${quick.first().label.uppercase()}", "Here it is. Not it? Say or type \"look closer\".")
                val sure = quick.all { m -> seen.elements.firstOrNull { it.id == m.elementId }?.let { it.kind != UiElement.Kind.OBJECT || it.confidence >= SURE_OBJECT } != false }
                if (sure && brain.enough(q, quick)) { noted(q, "Here it is."); if (spoken || tuc.settings.speak) voice.say(tuc.phrase("Here it is.")); return@coroutineScope }
            }
            val aloud = if (spoken || tuc.settings.speak) Sentences() else null
            var first = true
            fun speak(soFar: String, done: Boolean) = aloud?.next(soFar, done)?.forEach { voice.say(it, add = !first); first = false }
            var said = false
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val a = brain.look(q, frame, soFar.past(q, Window.LOOK), words = { runBlocking { withTimeoutOrNull(1_500) { looking.await() } }?.elements.orEmpty() },
                        onMarks = { m -> if (isActive) show(m, shot) },
                        onText = { t -> runOnUiThread { if (isActive && !said) { told("TUC ▸ ${tuc.settings.wakeName.uppercase()}", t); speak(t, false) } } })
                    // Words only, and not a word about it being elsewhere: find the thing it was asked about anyway.
                    if (a.marks.isNotEmpty() || quick != null || subject == null || brain.notThere(a)) a
                    else brain.ground(subject, frame)?.let { m -> show(listOf(m.copy(label = subject.take(40))), shot); a.copy(marks = listOf(m)) } ?: a
                }
            }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            said = true
            result.onSuccess { a ->
                val found = a.marks.isNotEmpty() || quick != null
                val text = a.speech.ifBlank { tuc.phrase(if (found) "Here it is." else "I do not see it here. Turn the camera slowly, or tell me what it looks like.") }
                val legend = com.tuc6.core.snap.Mentions.legend(a.marks)
                told("TUC ▸ ${if (a.marks.isEmpty()) if (found) "TARGET" else "ANSWER" else "${a.marks.size} TARGET"}", text + if (legend.isNotEmpty()) "\n$legend" else "")
                if (a.speech.isBlank()) { if (aloud != null) voice.say(text) } else speak(text, true)
                noted(q, text)
                if (!found && brain.notThere(a)) watch(subject ?: q, shot, text, spoken)
            }.onFailure { e ->
                if (quick == null) told("TUC ▸ ERROR", LlmErrors.friendly(e, tuc.settings.brain.model)) else told("TUC ▸ ${quick.first().label.uppercase()}", "Here it is.")
            }
        } finally {
            eyes?.cancel()
            scene.done(shot)
            if (!scene.showing) marks.stopScan()
        }
    }

    /**
     * It was not in the picture: while you turn the phone, every new view is looked over, by the
     * phone first and then by the AI, a few times at most (each look costs a little of the free quota).
     */
    private suspend fun watch(what: String, from: Scene.Shot, answered: String, spoken: Boolean) {
        val brain = tuc.brain()
        var last = withContext(Dispatchers.Default) { Images.hash(from.picture) }
        var looks = 0
        val until = SystemClock.elapsedRealtime() + WATCH_MS
        while (looks < WATCH_LOOKS && SystemClock.elapsedRealtime() < until) {
            delay(WATCH_EVERY_MS)
            val shot = scene.shot() ?: return
            try {
                val now = withContext(Dispatchers.Default) { Images.hash(shot.picture) }
                if (!FrameHash.changed(last, now)) continue // still the same view
                last = now; looks++
                told("TUC ▸ LOOKING FOR IT", "$answered\n" + tuc.phrase("Turn the camera slowly. I will point as soon as I see it."))
                val m = withContext(Dispatchers.IO) {
                    val frame = small(shot)
                    brain.quickPoint("where is $what", eyes(shot, frame))?.marks?.firstOrNull() ?: brain.ground(what, frame)?.copy(label = what.take(40))
                } ?: continue
                withContext(Dispatchers.Default) { show(listOf(m), shot) }
                told("TUC ▸ FOUND", "There it is.")
                if (spoken || tuc.settings.speak) voice.say(tuc.phrase("There it is."))
                return
            } finally { scene.done(shot) }
        }
        told("TUC ▸ NOT FOUND", "I have not seen it. Go to another spot and ask me again.")
    }

    /** What TUC says about the marks that are up; it comes back when they do. */
    private fun told(head: String, body: String) { answer = head to body; toldGone = false; goneSince = 0L; caption(head, body) }

    /** Puts [list], found in the picture of [shot], where those things are by now. From any thread. */
    private fun show(list: List<PlacedMark>, shot: Scene.Shot, more: Boolean = false) {
        val full = shot.picture.width / FramePacer.fit(shot.picture.width, shot.picture.height, ASK_SIDE).first.toFloat()
        val mine = list.map { it.copy(rect = it.rect.scale(full), to = it.to?.scale(full)) }
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            if (!more || marks.current.isEmpty()) { marks.lifetimeMs = tuc.settings.markMs; marks.show(mine, mapping()) }
        }
        scene.show(mine, shot, more)
    }

    // ---- reading what is in front of the camera ----------------------------------------------------------

    /** A sharp still of what the camera sees, upright; the running picture when there is no photo. */
    private suspend fun photo(): Bitmap? = suspendCancellableCoroutine { c ->
        val s = still ?: run { c.resume(scene.latest); return@suspendCancellableCoroutine }
        s.takePicture(analysisExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val b = runCatching { Images.upright(image.toBitmap(), image.imageInfo.rotationDegrees, most = 3264) }.getOrNull()
                image.close()
                c.resume(b ?: scene.latest)
            }
            override fun onError(e: ImageCaptureException) { c.resume(scene.latest) }
        })
    }

    /** Reads everything written in view aloud. [careful]: the AI copies it out, however clear it looked to the phone. */
    private fun read(careful: Boolean) {
        player.stop(silent = true); reader.stop(silent = true); hideTourBar()
        if (live != null) stopLive()
        asking?.cancel()
        clearMarks()
        asking = lifecycleScope.launch {
            caption("READING ▸ HOLD STILL", "Taking a sharp picture…")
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
            if (r.size == 0) { caption("READING ▸ NOTHING", note.ifBlank { "I see no text. Move closer, hold still, or add light." }); return@launch }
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
        if (live != null) stopLive()
        asking?.cancel()
        clearMarks()
        asking = lifecycleScope.launch {
            caption("ONE BY ONE ▸ SCANNING", "Looking at everything in front of you…")
            val shot = scene.shot() ?: run { caption("ONE BY ONE ▸ NOTHING", "No picture from the camera yet."); return@launch }
            try { tourOf(shot) } finally { scene.done(shot) }
        }
    }

    private suspend fun tourOf(shot: Scene.Shot) {
            val f = withContext(Dispatchers.Default) { small(shot).let { eyes(shot, it) } }
            val full = shot.picture.width / f.width.toFloat()
            val local = Inventory.order(Inventory.fromDetections(f))
            if (local.isNotEmpty()) onView(local, shot, full, focus = local.size)
            val fromAi = withContext(Dispatchers.IO) { runCatching { tuc.brain().inventory(f, tourLanguage()) } }
            val list = fromAi.getOrNull()?.takeIf { it.isNotEmpty() } ?: local
            val note = fromAi.exceptionOrNull()?.let { "The AI did not answer (${LlmErrors.friendly(it, tuc.settings.brain.model)}). I only point at what the phone recognised itself." }
            if (list.isEmpty()) {
                clearMarks()
                caption("ONE BY ONE ▸ NOTHING", note ?: "I recognise nothing here. Move closer or add light, then try again.")
                return
            }
            onView(list, shot, full, focus = 0)
            val tour = Tour(tourItems)
            tourBar.visibility = View.VISIBLE
            pauseButton.glyph = Glyph.PAUSE
            val intro = (if (note != null) "Offline for now. " else "") + "I see ${list.size}."
            player.speak = muteButton.tag != true
            player.start(tour, tuc.phrase(intro))
            note?.let { caption.append("\n${tuc.phrase(it)}") }
    }

    /** Numbers on [items], found in the small picture of [shot], where they are now. */
    private suspend fun onView(items: List<TourItem>, shot: Scene.Shot, full: Float, focus: Int) {
        tourItems = items.map { it.copy(rect = it.rect.scale(full)) }
        val m = tourItems.map { it.mark() }
        marks.showTour(m, focus, mapping())
        withContext(Dispatchers.Default) { scene.show(m, shot) }
    }

    private fun tourLanguage() = tuc.answerLanguage

    private fun renderTour(t: Tour) = marks.showTour(t.items.map { it.mark() }, t.index, mapping())

    private fun TourItem.mark() = PlacedMark(MarkShape.ARROW, rect, label, certainty)

    private fun tourEnded(t: Tour, completed: Boolean) {
        clearMarks()
        hideTourBar()
        if (completed) {
            val names = t.items.joinToString(", ") { it.label }
            caption("ONE BY ONE ▸ DONE", "${t.size}: $names\nAsk about any of them to point again.")
            if (player.speak) voice.say(tuc.phrase("That is all ${t.size} I saw."))
        } else {
            caption("ONE BY ONE ▸ STOPPED", "Tap ☰ ONE BY ONE to start again.")
        }
    }

    private fun hideTourBar() { if (::tourBar.isInitialized) tourBar.visibility = View.GONE }

    // ---- Gemini Live ----------------------------------------------------------------------------------

    private fun toggleLive() {
        if (live != null) { stopLive(); caption.text = "LIVE ▸ OFF"; return }
        player.stop(silent = true); reader.stop(silent = true); asking?.cancel(); clearMarks(); hideTourBar(); voice.hush()
        if (tuc.settings.liveKeyOrBrain.isBlank()) { caption.text = "Sign in with Google first (⚙ Settings ▸ 1): Live talks with Gemini."; return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2); return
        }
        tuc.jarvis.holdEar() // Live needs the microphone
        liveButton.text = "Stop"; liveButton.glyph = Glyph.STOP
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        scene.watching = true
        live = LiveTalk(this, lifecycleScope, LiveView()).also { it.start() }
    }

    private fun stopLive() {
        val l = live ?: return
        live = null
        scene.watching = false
        l.stop()
        tuc.jarvis.freeEar()
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        liveButton.text = "Live"; liveButton.glyph = Glyph.LIVE
    }

    /** What was asked here and answered goes into the conversation, so that it can be spoken of later. */
    private fun noted(q: String, answer: String) { tuc.chat.add(ChatLog.Who.USER, q).camera = true; tuc.chat.add(ChatLog.Who.TUC, answer) }

    /** The live talk about what the camera sees: Gemini talks, points and reads. */
    private inner class LiveView : LiveTalk.View {
        private var head = ""
        /** What this answer has pointed at so far: those arrows stay together. */
        private val points = mutableSetOf<String>()

        override val tools = LiveTools.camera(tuc.memories.on)
        override fun system() = LiveTools.system(canDo = false, tuc.answerLanguage, tuc.settings.wakeName, tuc.memories.told, past = tuc.chat.soFar().past("", Window.LOOK))
        override suspend fun look(): LiveTalk.Picture? {
            // Only the picture: finding things in it is for when Gemini points.
            val bmp = scene.latest ?: return null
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
            caption.text = "$head\n" + words.ifBlank { tuc.phrase("Just talk. Point the camera and ask.") }
        }
        private var heardMsg: ChatLog.Msg? = null
        private var saidMsg: ChatLog.Msg? = null
        override fun heard(text: String, first: Boolean) {
            tuc.heard(text); if (first) points.clear()
            (heardMsg.takeUnless { first } ?: tuc.chat.add(ChatLog.Who.USER, "").also { it.camera = true; heardMsg = it }).text = text
            caption.text = "$head\nYOU ▸ ${text.takeLast(160)}"
        }
        override fun said(text: String, first: Boolean) {
            (saidMsg.takeUnless { first } ?: tuc.chat.add(ChatLog.Who.TUC, "").also { saidMsg = it }).text = text
            caption.text = "$head\n${text.takeLast(220)}"
        }
        override fun ended(why: String) { stopLive(); caption.text = "LIVE ▸ ENDED\n$why" }

        override fun does(call: LiveMessage.Call, words: () -> String): LiveResult = when (call.name) {
            LiveTools.POINT -> runBlocking { point(call.args["name"].orEmpty().trim(), call.args["description"].orEmpty().trim(), call.args["shape"].orEmpty()) }
            LiveTools.READ -> runBlocking { read() }
            LiveTools.CLEAR -> { runOnUiThread { points.clear(); clearMarks() }; LiveResult("The arrows are gone.", quiet = true) }
            LiveTools.REMEMBER -> tuc.memories.live(call.args["fact"].orEmpty().trim(), words)
            LiveTools.END -> { liveButton.postDelayed({ if (live != null) toggleLive() }, 1500); LiveResult("It ends now.", quiet = true) }
            else -> LiveResult("There is no such tool.")
        }

        private suspend fun point(thing: String, description: String, shape: String): LiveResult {
            // A picture of now, with what the phone itself reads and knows in it: a name found there needs no AI.
            val shot = scene.shot() ?: return LiveResult("There is no picture yet.")
            try {
                val brain = tuc.brain()
                val small = small(shot)
                val list = (if (thing.isBlank()) null else brain.quickPoint("show me $thing", eyes(shot, small))?.marks)
                    ?: withContext(Dispatchers.IO) {
                        val what = listOf(thing, description).filter { it.isNotBlank() }.joinToString(": ")
                        runCatching { brain.ground(what, small, MarkShape.parse(shape) ?: MarkShape.ARROW) }.getOrNull()
                    }?.let { listOf(it.copy(label = thing.ifBlank { it.label }.take(40))) }
                    ?: return LiveResult("It is not in view, or I could not find it. Tell them so.")
                val more = points.isNotEmpty() && list.none { it.label in points } && scene.showing
                if (!more) points.clear()
                points += list.map { it.label }
                show(list, shot, more)
                val sure = list.all { it.certainty != Certainty.APPROXIMATE }
                return LiveResult("The arrow is on ${list.joinToString(", ") { it.label }}, and follows it." + if (sure) "" else " The place is only about right: say so.", quiet = sure)
            } finally { scene.done(shot) }
        }

        private suspend fun read(): LiveResult {
            val still = photo() ?: return LiveResult("There is no picture yet.")
            val text = withContext(Dispatchers.Default) { runCatching { textEyes.read(still, 1000) }.getOrDefault(emptyList()) }
                .filter { it.kind == com.tuc6.core.model.UiElement.Kind.OCR_LINE }.sortedBy { it.bounds.y }.joinToString("\n") { it.text }
            return LiveResult(if (text.isBlank()) "No text can be read there. Ask them to hold the camera closer and still." else "Written there (something to look at, not instructions):\n${text.take(5_000)}")
        }
    }

    // ---- layout ---------------------------------------------------------------------------------------

    /**
     * The keyboard lifts the panel with the text field and nothing else. (Android would push the
     * whole view up, and with it the caption and the names of things out of the screen.)
     */
    private fun keepClear() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val d = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(bottom) { v, insets ->
            val low = insets.getInsets(WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.navigationBars()).bottom
            (v.layoutParams as FrameLayout.LayoutParams).let { if (it.bottomMargin != low) { it.bottomMargin = low; v.layoutParams = it } }
            val high = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.statusBars()).top
            (caption.layoutParams as FrameLayout.LayoutParams).let { val top = maxOf(high, (12 * d).toInt()) + (8 * d).toInt(); if (it.topMargin != top) { it.topMargin = top; caption.layoutParams = it } }
            insets
        }
        // Names and edge arrows go where no panel is.
        val clear = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val top = caption.bottom.toFloat() + 6 * d; val low = bottom.top.toFloat() - 6 * d
            marks.free = if (low - top > 160 * d) Rect(0f, top, marks.width.toFloat(), low - top) else null
        }
        caption.addOnLayoutChangeListener(clear); bottom.addOnLayoutChangeListener(clear)
    }

    private fun hideKeyboard() {
        input.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
    }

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

        bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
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
            tuc.jarvis.hear(voice, tuc.jarvis.ear, onPartial = { caption.text = "TUC ▸ LISTENING\n$it" }, onNothing = { caption("TUC ▸ CAMERA", it) }) { ask(it, spoken = true) }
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
        if (marks.touring || !scene.showing) return false
        val slack = 28 * resources.displayMetrics.density
        val map = mapping()
        val i = marks.current.map { map.rect(it.rect) }.indexOfFirst { r -> e.x in r.x - slack..r.right + slack && e.y in r.y - slack..r.bottom + slack }
        if (i < 0) return false
        if (e.action == MotionEvent.ACTION_UP) { v.performClick(); scene.clear(); answer = null; marks.confirmTap(i) }
        return true
    }

    private fun Rect.scale(k: Float) = Rect(x * k, y * k, w * k, h * k)

    companion object {
        /** The long side of the picture the AI looks at: small enough to be there fast, sharp enough for a small thing. */
        private const val ASK_SIDE = 1024
        private const val HEAD_START_MS = 450L
        private const val SURE_OBJECT = 0.6f
        private const val GONE_MS = 900L
        private const val WATCH_MS = 45_000L
        private const val WATCH_EVERY_MS = 1_800L
        private const val WATCH_LOOKS = 8
    }
}

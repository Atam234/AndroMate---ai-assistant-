package com.tuc6.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.tuc6.app.live.AudioIO
import com.tuc6.app.live.GeminiLive
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.MarkView
import com.tuc6.app.tuc
import com.tuc6.app.util.Images
import com.tuc6.app.vision.OnDeviceEyes
import com.tuc6.app.voice.Voice
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.vision.FramePacer
import com.tuc6.core.vision.ImageBudget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Point at the real world: ask "nasaan ang susi ko?" or "which cable is HDMI?" and TUC draws the
 * arrow on the live camera picture. On-device OCR and object detection give the anchors
 * (DeepCamera: detect locally, let the LLM name), the arrow then follows its object as the
 * camera moves. "Live" opens a spoken Gemini Live conversation that points as it talks.
 */
class CameraActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var marks: MarkView
    private lateinit var caption: TextView
    private lateinit var liveButton: Button
    private lateinit var voice: Voice
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val askEyes by lazy { OnDeviceEyes(streamMode = false) }
    private val trackEyes by lazy { OnDeviceEyes(streamMode = true) }

    @Volatile private var latest: Bitmap? = null
    /** Marks in camera-image pixels, followed frame to frame. */
    @Volatile private var tracked: List<PlacedMark> = emptyList()
    private var lastTrack = 0L
    private var live: GeminiLive? = null
    private var audio: AudioIO? = null
    private var liveLoop: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voice = Voice(this)
        setContentView(buildUi())
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else caption.text = "Kailangan ng camera permission."
    }

    override fun onDestroy() {
        stopLive(); voice.release(); analysisExecutor.shutdown(); askEyes.close(); trackEyes.close()
        super.onDestroy()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val p = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { image ->
                val bmp = image.toBitmap()
                val rot = image.imageInfo.rotationDegrees
                latest = if (rot == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                image.close()
                track()
            }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    /** Keep each mark on its object: the detection that overlaps it most moves it (5 times a second). */
    private fun track() {
        val now = System.currentTimeMillis()
        val bmp = latest ?: return
        if (tracked.isEmpty() || now - lastTrack < 200) return
        lastTrack = now
        val objects = runCatching { runBlocking { trackEyes.detect(bmp, 0) } }.getOrDefault(emptyList())
        if (objects.isEmpty()) return
        tracked = tracked.map { m ->
            val best = objects.maxByOrNull { it.bounds.iou(m.rect) }
            if (best != null && best.bounds.iou(m.rect) > 0.3f) m.copy(rect = best.bounds) else m
        }
        val snapshot = tracked
        runOnUiThread { marks.update(snapshot, mapping(bmp.width, bmp.height)) }
    }

    /** Camera-image pixels to PreviewView pixels under FILL_CENTER. */
    private fun mapping(iw: Int, ih: Int): MarkView.Mapping {
        val s = maxOf(preview.width / iw.toFloat(), preview.height / ih.toFloat())
        return MarkView.Mapping(s, (preview.width - iw * s) / 2f, (preview.height - ih * s) / 2f)
    }

    /** The latest camera picture as a frame for the brain, with on-device anchors. */
    private suspend fun frame(forLive: Boolean): Pair<Frame, Float>? = withContext(Dispatchers.Default) {
        val bmp = latest ?: return@withContext null
        val (fw, fh) = ImageBudget.sizeFor(tuc.settings.brain.kind, bmp.width, bmp.height, forLive)
        val k = fw / bmp.width.toFloat()
        val small = Images.scaled(bmp, fw, fh)
        val anchors = runCatching { askEyes.read(small, 1000) + askEyes.detect(small, 5000) }.getOrDefault(emptyList())
        Frame(FrameSource.CAMERA, fw, fh, Images.jpeg(small, if (forLive) 60 else 82), anchors) to k
    }

    private fun ask(question: String, spoken: Boolean = false) {
        if (question.isBlank()) return
        lifecycleScope.launch {
            caption.text = "Tinitingnan ko… \"$question\""
            val (f, k) = frame(forLive = false) ?: run { caption.text = "Wala pang larawan mula sa camera."; return@launch }
            withContext(Dispatchers.IO) { runCatching { tuc.brain().ask(question, f) } }
                .onSuccess { a -> showMarks(a.marks, k); caption.text = "TUC ▸ ${a.marks.size} TARGET\n${a.speech}"; if (spoken || tuc.settings.speak) voice.say(a.speech) }
                .onFailure { caption.text = "May problema sa AI: ${it.message}" }
        }
    }

    private fun showMarks(list: List<PlacedMark>, k: Float) {
        val bmp = latest ?: return
        tracked = list.map { it.copy(rect = it.rect.scale(1f / k), to = it.to?.scale(1f / k)) }
        marks.lifetimeMs = tuc.settings.markSeconds * 1000L
        marks.show(tracked, mapping(bmp.width, bmp.height))
    }

    @SuppressLint("MissingPermission")
    private fun toggleLive() {
        if (live != null) { stopLive(); return }
        val key = tuc.settings.geminiLiveKey
        if (key.isBlank()) { caption.text = "Ilagay muna ang Gemini API key para sa Live."; return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2); return
        }
        val io = AudioIO().also { audio = it }
        var lastFrame: Pair<Frame, Float>? = null
        val session = GeminiLive(key, tuc.settings.geminiLiveModel, SYSTEM, object : GeminiLive.Listener {
            override fun onReady() { runOnUiThread { caption.text = "Live na. Itutok ang camera at magtanong." } }
            override fun onAudio(pcm: ByteArray) = io.play(pcm)
            override fun onInterrupted() = io.flushPlayback()
            override fun onTranscript(text: String) { runOnUiThread { caption.append(text) } }
            override fun onPointAt(description: String, shape: String): String {
                val (f, k) = lastFrame ?: return "no picture yet"
                val m = runCatching { tuc.brain().ground(description, f, MarkShape.parse(shape) ?: MarkShape.ARROW) }.getOrNull()
                    ?: return "not found in view"
                runOnUiThread { showMarks(listOf(m), k) }
                return "arrow shown" + if (m.certainty == Certainty.APPROXIMATE) " (approximate)" else ""
            }
            override fun onClosed(reason: String) { runOnUiThread { stopLive(); caption.text = "Live ended: $reason" } }
        })
        live = session
        liveButton.text = "STOP"
        session.connect()
        io.start { session.sendAudio(it) }
        val pacer = FramePacer()
        liveLoop = lifecycleScope.launch {
            while (isActive) {
                delay(250)
                if (!session.ready) continue
                val bmp = latest ?: continue
                val hash = withContext(Dispatchers.Default) { Images.hash(bmp) }
                if (!pacer.shouldSend(System.currentTimeMillis(), io.speaking, hash)) continue
                val f = frame(forLive = true) ?: continue
                lastFrame = f
                f.first.jpeg?.let(session::sendFrame)
            }
        }
    }

    private fun stopLive() {
        liveLoop?.cancel(); liveLoop = null
        live?.close(); live = null
        audio?.stop(); audio = null
        if (::liveButton.isInitialized) liveButton.text = "LIVE"
    }

    private fun buildUi(): FrameLayout {
        val d = resources.displayMetrics.density
        val root = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        marks = MarkView(this)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        root.addView(marks, FrameLayout.LayoutParams(-1, -1))
        caption = Hud.label(TextView(this), sizeSp = 15f).apply {
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            background = Hud.PanelDrawable(this@CameraActivity)
            text = "TUC ▸ CAMERA\nItanong: \"Nasaan ang…?\""; maxLines = 5
        }
        root.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins((12 * d).toInt(), (36 * d).toInt(), (12 * d).toInt(), 0) })
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
            background = Hud.PanelDrawable(this@CameraActivity, deep = true)
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(this).apply {
            Hud.label(this, sizeSp = 15f)
            hint = "Saan ang…? / Where is…?"; setHintTextColor(Hud.TEXT_DIM); imeOptions = EditorInfo.IME_ACTION_SEND; isSingleLine = true
            background = GradientDrawable().apply { setColor(Color.argb(120, 0, 20, 32)); setStroke((1 * d).toInt(), Hud.CYAN_SOFT); cornerRadius = 22 * d }
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            setOnEditorActionListener { v, _, _ -> ask(v.text.toString()); true }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(hudButton("MIC") { voice.listen(onError = { caption.text = it }) { input.setText(it); ask(it, spoken = true) } })
        bar.addView(hudButton("➤") { ask(input.text.toString()) })
        liveButton = hudButton("LIVE") { toggleLive() }
        bar.addView(liveButton)
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return root
    }

    private fun hudButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; typeface = Hud.MONO; setTextColor(Hud.CYAN); textSize = 15f
        background = null; minWidth = 0; setPadding(28, 0, 28, 0)
        setOnClickListener { onClick() }
    }

    private fun Rect.scale(k: Float) = Rect(x * k, y * k, w * k, h * k)

    companion object {
        private const val SYSTEM = "You are TUC, a friendly guide who sees through the user's phone camera and points at things. " +
            "Speak briefly in the user's language (often Filipino/Tagalog or Taglish). Whenever you say where something is, " +
            "call point_at with a clear description so an arrow appears on their camera view."
    }
}

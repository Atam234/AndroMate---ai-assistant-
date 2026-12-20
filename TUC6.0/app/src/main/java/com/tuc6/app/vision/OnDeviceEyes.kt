package com.tuc6.app.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlinx.coroutines.tasks.await

/**
 * What the phone sees by itself, before any LLM: OCR lines and words (the Windows OCR role in
 * Nus and TutorialOverlay, for apps and camera views with no accessibility labels) and tracked
 * objects (DeepCamera's local detection). Everything here is an anchor a mark can snap onto.
 */
class OnDeviceEyes(streamMode: Boolean) {
    private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val objects = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(if (streamMode) ObjectDetectorOptions.STREAM_MODE else ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build(),
    )

    /** OCR lines (and words when [words]) with ids from [firstId], in [bitmap] pixels. */
    suspend fun read(bitmap: Bitmap, firstId: Int, words: Boolean = true): List<UiElement> {
        val result = text.process(InputImage.fromBitmap(bitmap, 0)).await()
        val out = mutableListOf<UiElement>()
        var id = firstId
        for (block in result.textBlocks) for (line in block.lines) {
            val box = line.boundingBox ?: continue
            out += UiElement(id++, line.text, "Text", box.toRect(), UiElement.Kind.OCR_LINE)
            if (words && line.elements.size > 1) for (w in line.elements) {
                val wb = w.boundingBox ?: continue
                out += UiElement(id++, w.text, "Word", wb.toRect(), UiElement.Kind.OCR_WORD)
            }
        }
        return out
    }

    /** Detected objects; the id is the tracking id (stable across frames in stream mode) plus [firstId]. */
    suspend fun detect(bitmap: Bitmap, firstId: Int): List<UiElement> =
        objects.process(InputImage.fromBitmap(bitmap, 0)).await().mapIndexed { i, o -> o.toElement(firstId + (o.trackingId ?: i)) }

    fun close() { text.close(); objects.close() }

    private fun DetectedObject.toElement(id: Int): UiElement {
        val label = labels.maxByOrNull { it.confidence }?.text ?: "object"
        return UiElement(id, label, "Object", boundingBox.toRect(), UiElement.Kind.OBJECT)
    }
}

fun android.graphics.Rect.toRect() = Rect(left.toFloat(), top.toFloat(), width().toFloat(), height().toFloat())

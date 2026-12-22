package com.tuc6.app.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlinx.coroutines.tasks.await

/**
 * What the phone reads by itself, before any LLM: OCR lines and words (the Windows OCR role in
 * Nus and TutorialOverlay, for apps and camera views with no accessibility labels). Named objects
 * come from [ObjectEyes]. Everything here is an anchor a mark can snap onto.
 */
class OnDeviceEyes {
    private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** OCR lines (and words when [words]) with ids from [firstId], in [bitmap] pixels. */
    suspend fun read(bitmap: Bitmap, firstId: Int, words: Boolean = true): List<UiElement> {
        val result = text.process(InputImage.fromBitmap(bitmap, 0)).await()
        val out = mutableListOf<UiElement>()
        var id = firstId
        for (block in result.textBlocks) for (line in block.lines) {
            val box = line.boundingBox ?: continue
            out += UiElement(id++, line.text, "Text", box.toRect(), UiElement.Kind.OCR_LINE, confidence = line.confidence.takeIf { it > 0f } ?: 1f)
            if (words && line.elements.size > 1) for (w in line.elements) {
                val wb = w.boundingBox ?: continue
                out += UiElement(id++, w.text, "Word", wb.toRect(), UiElement.Kind.OCR_WORD)
            }
        }
        return out
    }

    fun close() { text.close() }
}

fun android.graphics.Rect.toRect() = Rect(left.toFloat(), top.toFloat(), width().toFloat(), height().toFloat())

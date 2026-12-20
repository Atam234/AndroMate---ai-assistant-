package com.tuc6.app.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement

/**
 * Named objects in the camera view, found on the phone itself (DeepCamera's idea: detect locally,
 * let the LLM name and explain). EfficientDet-Lite2 knows the 80 COCO classes: people, cups,
 * bottles, chairs, laptops, phones, keyboards, books, clocks, scissors, cars, dogs, cats and more,
 * each with a real box. ML Kit's default detector only said "Home good" or "Food".
 *
 * One detector, used from one thread at a time ([detect] is synchronized). Loading it can fail
 * on an odd phone; then TUC simply has no object anchors and the AI does the finding.
 */
class ObjectEyes(context: Context) {
    private val detector: ObjectDetector? = runCatching {
        ObjectDetector.createFromOptions(
            context.applicationContext,
            ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                .setRunningMode(RunningMode.IMAGE)
                .setMaxResults(MAX_RESULTS)
                .setScoreThreshold(MIN_SCORE)
                .build(),
        )
    }.onFailure { Log.w("TUC", "object detector unavailable", it) }.getOrNull()

    val available: Boolean get() = detector != null

    /** Objects in [bitmap] pixels, ids from [firstId] in order of confidence. */
    @Synchronized
    fun detect(bitmap: Bitmap, firstId: Int, minScore: Float = MIN_SCORE): List<UiElement> {
        val d = detector ?: return emptyList()
        val result = runCatching { d.detect(BitmapImageBuilder(bitmap).build()) }.getOrNull() ?: return emptyList()
        return result.detections()
            .mapNotNull { det ->
                val best = det.categories().filter { it.categoryName().isNotBlank() && it.categoryName() != "???" }.maxByOrNull { it.score() } ?: return@mapNotNull null
                if (best.score() < minScore) return@mapNotNull null
                val b = det.boundingBox()
                val r = Rect(b.left, b.top, b.width(), b.height())
                if (r.w < 4f || r.h < 4f) null else Triple(best.categoryName(), best.score(), r)
            }
            .sortedByDescending { it.second }
            .mapIndexed { i, (name, score, r) -> UiElement(firstId + i, name, "Object", r, UiElement.Kind.OBJECT, confidence = score) }
    }

    @Synchronized
    fun close() { runCatching { detector?.close() } }

    companion object {
        const val MODEL = "efficientdet_lite2.tflite"
        const val MAX_RESULTS = 15
        const val MIN_SCORE = 0.3f
    }
}

package com.tuc6.core.lesson

import com.tuc6.core.model.Frame
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.Rect
import com.tuc6.core.snap.Snapper
import com.tuc6.core.vision.FrameHash
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A step-by-step lesson drawn over any app, after TutorialOverlay: each step has a target, a
 * "why" (shows where, explains why, so next time no help is needed) and a condition that
 * completes it by itself. The brain writes the JSON; [LessonRunner] plays it on the phone.
 */
@Serializable
data class Lesson(val title: String, val app: String = "", val steps: List<Step>)

@Serializable
data class Step(
    val title: String,
    val why: String = "",
    /** On-screen words of the thing to tap or look at. */
    val target: String = "",
    val shape: String = "ARROW",
    val until: Until = Until("tap"),
)

/** tap: the target was tapped. change: the screen changed. text: these words appeared. manual: Next button. */
@Serializable
data class Until(val type: String, val text: String = "", @SerialName("timeout_ms") val timeoutMs: Long = 0)

class LessonRunner(val lesson: Lesson, private val snapper: Snapper = Snapper()) {
    var index = 0
        private set
    private var startHash: LongArray? = null
    val step: Step? get() = lesson.steps.getOrNull(index)
    val finished: Boolean get() = index >= lesson.steps.size

    /** Where the current step points on this frame, or null when its target is not visible. */
    fun target(frame: Frame): Rect? {
        val s = step ?: return null
        if (s.target.isBlank()) return null
        return snapper.byWords(s.target, MarkShape.parse(s.shape) ?: MarkShape.ARROW, frame)?.bounds
    }

    fun begin(hash: LongArray?) { startHash = hash }

    /** Feed every new frame; returns true when the step was completed and the runner moved on. */
    fun onFrame(frame: Frame, hash: LongArray?): Boolean {
        val s = step ?: return false
        val done = when (s.until.type) {
            "change" -> startHash != null && FrameHash.changed(startHash, hash)
            "text" -> s.until.text.isNotBlank() && snapper.byWords(s.until.text, MarkShape.BOX, frame) != null
            else -> false
        }
        if (done) advance(hash)
        return done
    }

    /** A tap the accessibility service saw, at [x],[y] in frame pixels, on the element [tapped]. */
    fun onTap(x: Float, y: Float, frame: Frame, hash: LongArray?): Boolean {
        val s = step ?: return false
        if (s.until.type != "tap") return false
        val r = target(frame) ?: return false
        val hit = Rect(r.x - 12, r.y - 12, r.w + 24, r.h + 24).contains(com.tuc6.core.model.Pt(x, y))
        if (hit) advance(hash)
        return hit
    }

    fun next(hash: LongArray?) = advance(hash)

    private fun advance(hash: LongArray?) { index++; startHash = hash }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        fun parse(text: String): Lesson {
            val start = text.indexOf('{'); val end = text.lastIndexOf('}')
            require(start >= 0 && end > start) { "no lesson JSON in the reply" }
            return json.decodeFromString(Lesson.serializer(), text.substring(start, end + 1))
        }

        /** What the brain is asked when the user wants to be taught, not just shown. */
        fun prompt(goal: String) = """
Write a short lesson that teaches the user to do this on their phone: $goal
Start from the screen in the picture. Reply with JSON only, in this form:
{"title":"Turn on dark mode","app":"Settings","steps":[
 {"title":"Open Display","why":"Brightness and dark mode live under Display.","target":"Display","until":{"type":"tap"}},
 {"title":"Turn on Dark theme","why":"This switch changes every app that follows the system.","target":"Dark theme","until":{"type":"change"}}]}
"target" is the exact words on the thing to tap. "until" is "tap", "change", "text" (with "text": words that appear when done) or "manual".
Three to eight steps. Never make a step that pays, sends or deletes without saying so in "why".
""".trim()
    }
}

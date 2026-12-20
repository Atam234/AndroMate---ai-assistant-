package com.tuc6.core.model

/** Where a frame came from. Screen frames have an accessibility tree; camera frames do not. */
enum class FrameSource { SCREEN, CAMERA }

/**
 * Something the OS or an on-device model reports with a real rectangle: an accessibility
 * node (Android's counterpart of Windows UI Automation / macOS AX in Nus, TutorialOverlay and
 * bigarrow), an OCR word or line, or a detected object (the DeepCamera way: local detection
 * first, the LLM only names things).
 */
data class UiElement(
    val id: Int,
    val text: String,
    val role: String,
    val bounds: Rect,
    val kind: Kind = Kind.NODE,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val password: Boolean = false,
    val packageName: String = "",
    /** How sure the on-device detector is (objects only); 1 for everything the OS reports. */
    val confidence: Float = 1f,
) {
    enum class Kind { NODE, OCR_WORD, OCR_LINE, OBJECT }
}

/**
 * One look at the world: the picture the model sees plus everything that can anchor a mark.
 * [jpeg] is already scaled to the frame's [width] x [height]; element bounds use the same pixels.
 */
class Frame(
    val source: FrameSource,
    val width: Int,
    val height: Int,
    val jpeg: ByteArray?,
    val elements: List<UiElement> = emptyList(),
    val appPackage: String = "",
) {
    val bounds: Rect get() = Rect(0f, 0f, width.toFloat(), height.toFloat())
}

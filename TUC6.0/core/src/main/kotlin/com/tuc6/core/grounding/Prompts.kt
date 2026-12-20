package com.tuc6.core.grounding

import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.UiElement
import com.tuc6.core.safety.Guard

/**
 * What the brain is told. Short and flat, with every tag shown as a real example (Nus: small
 * models copy a "<target>" pattern letter for letter). The numbered element list follows
 * TutorialOverlay's inspect: a number per control so the model can name one exactly.
 */
object Prompts {
    const val MAX_ELEMENTS = 120
    private const val NAME_CLIP = 60
    private const val MAX_TURNS = 4

    /** Control kinds whose names are UI labels; other text stays on the phone (Nus fastpoint). */
    private val SENT_ROLES = setOf("Button", "ImageButton", "TextView", "CheckBox", "Switch", "RadioButton", "EditText", "Tab", "MenuItem", "Spinner", "ImageView", "ToggleButton", "View")

    fun system(source: FrameSource, coords: CoordSpace, language: String): String {
        val where = if (source == FrameSource.SCREEN) "their phone screen" else "what their phone camera sees right now"
        val place = when (coords) {
            is CoordSpace.Pixels -> "in pixels of this ${coords.width}x${coords.height} image: left,top,right,bottom"
            CoordSpace.Thousand -> "on a 0-1000 scale of the image: left,top,right,bottom"
        }
        return listOf(
            "You are TUC, a guide who points. You see $where. Answer the question in one to three short sentences, the way a friend beside them would, and point at what you talk about.",
            "Right after a sentence that mentions something visible, add one mark tag. A tag goes after the sentence, never inside it. The tags, each shown as an example:",
            "[ARROW:\"Wi-Fi\"]  an arrow to one button, icon or label, named by the words on it, in quotes. When it is in the numbered list, its number works too: [ARROW:12]",
            "[CIRCLE:\"Battery\"]  a ring round a small thing. [BOX:\"Recent apps\"]  a frame round a whole area, named by its heading.",
            "[UNDERLINE:\"Total due\"]  a line under words; copy two to eight words exactly as written.",
            "[ARROW:\"Total\" -> \"Tax\"]  a line from one thing to another, when one explains the other.",
            "For a thing with no words on it (an icon, a photo, an object in the camera view), give its place $place, then what it is: [ARROW:120,340,180,400:the gear icon]",
            "[FIND:the small blue gear icon at the top]  when you are unsure where it is: describe it and a grounding model will find it.",
            "If what they need is not on this screen, say where to go first and point at the first step. Mark one to three things, only things really here. Never say a tag, number or coordinate out loud.",
            "Never tell them to tap something that pays, sends, deletes or confirms without saying so plainly first.",
            "Reply in $language.",
        ).joinToString("\n")
    }

    /** The numbered controls, safe to send: labels only, private fields redacted. */
    fun elementList(frame: Frame, coords: CoordSpace): String {
        val lines = frame.elements.asSequence()
            .filter { it.kind != UiElement.Kind.OCR_WORD }
            .filter { it.kind != UiElement.Kind.NODE || it.role in SENT_ROLES || it.clickable }
            .map(Guard::redact)
            .filter { it.text.isNotBlank() }
            .take(MAX_ELEMENTS)
            .map { e ->
                val tap = if (e.clickable) " tap" else ""
                "${e.id}: ${e.role}$tap \"${clip(e.text)}\" @${box(e, frame, coords)}"
            }.toList()
        if (lines.isEmpty()) return ""
        val scale = if (coords is CoordSpace.Pixels) "pixel boxes of the ${frame.width}x${frame.height} image" else "boxes on the 0-1000 scale"
        return "Numbered things on the ${if (frame.source == FrameSource.SCREEN) "screen" else "image"} ($scale):\n" + lines.joinToString("\n")
    }

    private fun box(e: UiElement, frame: Frame, coords: CoordSpace): String {
        val b = e.bounds
        val (sx, sy) = if (coords is CoordSpace.Pixels) 1f to 1f else 1000f / frame.width to 1000f / frame.height
        return listOf(b.x * sx, b.y * sy, b.right * sx, b.bottom * sy).joinToString(",") { it.toInt().toString() }
    }

    /** [history] is the chat so far, oldest first: (user, TUC) pairs. Only the last few go along. */
    fun user(question: String, frame: Frame, coords: CoordSpace, history: List<Pair<String, String>> = emptyList()): String {
        val list = elementList(frame, coords)
        val app = if (frame.appPackage.isNotBlank()) "App in front: ${frame.appPackage}\n" else ""
        return buildString {
            if (history.isNotEmpty()) {
                append("Earlier in this chat (the screen may have changed since):\n")
                history.takeLast(MAX_TURNS).forEach { (q, a) -> append("User: ").append(clip(q, 300)).append("\nTUC: ").append(clip(a, 400)).append('\n') }
                append('\n')
            }
            append(app)
            if (list.isNotEmpty()) append(list).append("\n\n")
            append("Question: ").append(question)
        }
    }

    /** UGround's own grounding prompt, word for word: one description in, one (x, y) out. */
    fun uground(description: String) = """
  Your task is to help the user identify the precise coordinates (x, y) of a specific area/element/object on the screen based on a description.

  - Your response should aim to point to the center or a representative point within the described area/element/object as accurately as possible.
  - If the description is unclear or ambiguous, infer the most relevant area or element based on its likely context or purpose.
  - Your answer should be a single string (x, y) corresponding to the point of the interest.

  Description: $description

  Answer:"""

    private fun clip(s: String, max: Int = NAME_CLIP): String {
        val t = s.replace(Regex("\\s+"), " ").trim().replace("\"", "'")
        return if (t.length > max) t.take(max - 1) + "…" else t
    }
}

package com.tuc6.core.snap

import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.UiElement
import com.tuc6.core.safety.Guard

/**
 * "Ituro mo lahat": several things at once. Two jobs:
 *
 * - [wantsMany] tells a question (or an answer) about several things from one about one thing,
 *   so the AI is asked to mark every one of them instead of "one to three".
 * - [mentioned] finds the things an answer names but did not mark. Small models list five apps
 *   in words and tag two; every name in the answer that is written on a control on the screen
 *   gets its mark anyway, so nothing named is skipped.
 */
object Mentions {
    const val MAX_MANY = 12

    private val MANY = listOf(
        "lahat", "silang lahat", "bawat", "isa isa", "isa isahin", "ano ano", "anu ano", "alin alin", "sino sino", "saan saan",
        "dalawa", "tatlo", "apat", "lima", "anim",
        "all", "every", "each", "both", "one by one", "all of them", "list",
    ).map(TextMatch::normalize)
    private val COUNT = Regex("""\b([2-9]|1[0-2])\b""")

    /** Generic words that name no particular thing, even when a control says them. */
    private val GENERIC = setOf(
        "ok", "okay", "back", "home", "more", "menu", "close", "done", "next", "yes", "no", "on", "off", "all", "apps", "app",
        "search", "cancel", "open", "dito", "ito", "oo", "hindi",
    )

    /** The numbers on the screen with their names: "1 Claude · 2 ChatGPT · 3 Gemini". Empty for one mark. */
    fun legend(marks: List<PlacedMark>): String =
        if (marks.size < 2) "" else marks.mapIndexed { i, m -> "${i + 1} ${m.label.ifBlank { "?" }}" }.joinToString(" · ")

    fun wantsMany(text: String): Boolean {
        val t = " ${TextMatch.normalize(text)} "
        return MANY.any { it.isNotBlank() && " $it " in t } || COUNT.containsMatchIn(t)
    }

    /**
     * Controls (and read lines) named word for word in [speech] that no mark in [already] covers,
     * in the order the answer names them. Never a password field, a sensitive or an irreversible control.
     */
    fun mentioned(speech: String, frame: Frame, already: List<PlacedMark>, max: Int = MAX_MANY): List<PlacedMark> {
        val said = " ${TextMatch.normalize(speech)} "
        if (said.isBlank()) return emptyList()
        val found = frame.elements.asSequence()
            .filter { it.kind == UiElement.Kind.NODE || it.kind == UiElement.Kind.OCR_LINE || it.kind == UiElement.Kind.OBJECT }
            .filter { !it.password && !Guard.sensitive(it.text) && !Guard.irreversible(it.text) }
            .mapNotNull { e ->
                // A detected object is found by its English or its Tagalog name.
                val names = if (e.kind == UiElement.Kind.OBJECT) listOf(e.text, Lexicon.tagalog(e.text)) else listOf(e.text)
                names.map(TextMatch::normalize).distinct()
                    .filter { it.length in 3..40 && it !in GENERIC }
                    .map { it to said.indexOf(" $it ") }.filter { it.second >= 0 }
                    .minByOrNull { it.second }?.let { (name, at) -> Triple(e, name, at) }
            }
            .toList()
        val out = mutableListOf<PlacedMark>()
        val taken = already.map { it.rect }.toMutableList()
        // One mark per name: the tappable one, then the smallest (a label inside its button is the same thing).
        for ((e, _, _) in found.groupBy { it.second }.values
            .map { same -> same.sortedWith(compareByDescending<Triple<UiElement, String, Int>> { it.first.clickable }.thenBy { it.first.bounds.area }).first() }
            .sortedBy { it.third }) {
            if (out.size >= max) break
            if (taken.any { it.iou(e.bounds) > 0.3f || it.contains(e.bounds.center) || e.bounds.contains(it.center) }) continue
            val label = e.text
            out += PlacedMark(MarkShape.ARROW, e.bounds, label.take(40), Certainty.CONFIRMED, elementId = e.id)
            taken += e.bounds
        }
        return out
    }
}

package com.tuc6.core.snap

import com.tuc6.core.model.Frame
import com.tuc6.core.model.UiElement
import com.tuc6.core.safety.Guard

/**
 * The quick pointer (Nus' "System One" fastpoint): when the question plainly names a control that
 * is on the screen ("where is Wi-Fi", "saan ang Settings"), the arrow goes out at once from the
 * accessibility tree, in milliseconds, while the model still reads the picture. The model's answer
 * always wins afterwards. Irreversible and sensitive controls are never quick-pointed.
 */
object FastPointer {
    const val CONFIDENCE = 0.85f
    const val MARGIN = 0.35f

    private val LEADS = listOf(
        "where is the", "where is", "where's", "where are", "how do i find", "find the", "find", "show me the", "show me",
        "point to the", "point to", "point at", "tap", "click", "press", "open",
        "nasaan ang", "nasaan ang mga", "nasaan", "saan ang", "saan ko makikita ang", "saan makikita ang", "saan",
        "hanapin ang", "hanapin", "ituro ang", "ituro mo ang", "ituro", "ipakita ang", "ipakita", "pindutin ang", "pindutin",
        "buksan ang", "buksan",
        "pakituro ang", "pakituro", "ituro mo sa akin ang", "ituro mo sa akin kung nasaan ang", "ituro mo nga ang", "ituro mo kung nasaan ang",
        "ipakita mo ang", "ipakita mo sa akin ang", "pakipakita ang", "pakita ang", "asan ang", "asan", "nasan ang", "nasan", "san ang",
        "where can i find the", "where can i find", "locate the", "locate",
    ).sortedByDescending { it.length }
    private val TRAILS = listOf("button", "icon", "menu", "option", "setting", "please", "po", "dito", "sa screen", "on the screen", "on screen")

    /** The words the question names, or null when it is not a plain "where is X". */
    fun subject(question: String): String? {
        var q = TextMatch.normalize(question)
        val lead = LEADS.firstOrNull { q.startsWith("$it ") } ?: return null
        q = q.removePrefix(lead).trim()
        var changed = true
        while (changed) {
            changed = false
            for (t in TRAILS) if (q.endsWith(" $t")) { q = q.removeSuffix(" $t").trim(); changed = true }
        }
        return q.takeIf { it.isNotBlank() && it.split(' ').size <= 5 }
    }

    /** The one control the question names, when it is clear enough to point before the model answers. */
    fun pick(question: String, frame: Frame): UiElement? {
        val want = subject(question) ?: return null
        // "Nasaan ang orasan" on an English screen, or a camera detection called "clock".
        val names = Lexicon.alternatives(want).ifEmpty { listOf(want) }
        val scored = frame.elements
            .filter { it.kind == UiElement.Kind.NODE || it.kind == UiElement.Kind.OCR_LINE || it.kind == UiElement.Kind.OBJECT }
            .filter { !it.password && !Guard.sensitive(it.text) && !Guard.irreversible(it.text) }
            .map { e -> e to names.maxOf { TextMatch.score(it, e.text) } }
            .sortedByDescending { it.second }
        val best = scored.firstOrNull() ?: return null
        val second = scored.drop(1).firstOrNull { !sameThing(it.first, best.first) }?.second ?: 0f
        return best.first.takeIf { best.second >= CONFIDENCE && best.second - second >= MARGIN }
    }

    /** A label and the button that wraps it are one thing, not two rivals. */
    private fun sameThing(a: UiElement, b: UiElement) =
        a.bounds.contains(b.bounds.center) || b.bounds.contains(a.bounds.center)
}

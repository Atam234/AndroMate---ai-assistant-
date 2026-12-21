package com.tuc6.core.agent

import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement

/**
 * The screen's controls from `uiautomator dump` (run through Shizuku or root), for when the
 * accessibility service is off: the same list of named controls the accessibility tree gives,
 * so the agent can still see what to tap. Bounds are screen pixels.
 */
object UiDump {
    private val NODE = Regex("<node\\b([^>]*)>")
    private val ATTR = Regex("([a-z-]+)=\"([^\"]*)\"")
    private val BOUNDS = Regex("\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]")

    /** Every node with a name, numbered from 1, our own app ([skipPackage]) left out. */
    fun parse(xml: String, skipPackage: String = "", max: Int = 600): Pair<List<UiElement>, String> {
        val out = mutableListOf<UiElement>()
        var foreground = ""
        for (m in NODE.findAll(xml)) {
            if (out.size >= max) break
            val a = ATTR.findAll(m.groupValues[1]).associate { it.groupValues[1] to unescape(it.groupValues[2]) }
            val pkg = a["package"].orEmpty()
            if (pkg == skipPackage && skipPackage.isNotEmpty()) continue
            if (foreground.isEmpty() && pkg.isNotEmpty() && pkg != "com.android.systemui") foreground = pkg
            val label = listOf(a["text"], a["content-desc"], a["hint"]).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
            val b = BOUNDS.find(a["bounds"].orEmpty()) ?: continue
            val (l, t, r, btm) = b.groupValues.drop(1).map { it.toFloat() }
            if (label.isEmpty() || r - l <= 2f || btm - t <= 2f) continue
            out += UiElement(
                id = out.size + 1,
                text = label,
                role = a["class"].orEmpty().substringAfterLast('.').ifEmpty { "View" },
                bounds = Rect(l, t, r - l, btm - t),
                clickable = a["clickable"] == "true",
                editable = a["class"].orEmpty().endsWith("EditText"),
                password = a["password"] == "true",
                packageName = pkg,
            )
        }
        return out to foreground
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#10;", " ").replace("&amp;", "&")
}

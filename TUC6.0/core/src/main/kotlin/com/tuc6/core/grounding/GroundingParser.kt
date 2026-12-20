package com.tuc6.core.grounding

import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.MarkTarget
import com.tuc6.core.model.NormRect
import com.tuc6.core.model.RawMark
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reads where a model wants to point, whatever dialect it speaks:
 *
 * - TUC / Nus mark tags after a sentence: `[ARROW:"Wi-Fi"]`, `[CIRCLE:12]`, `[BOX:0.1,0.2,0.4,0.3:the chart]`,
 *   `[ARROW:"Total" -> "14"]`, `[UNDERLINE:"Total due"]`, `[WRONG:"27" = 15]`, `[FIND:the red mug]`.
 * - UGround (OSU NLP): a bare `(x, y)` in 0..1000.
 * - Xiaomi-Lens-0: `<bbox>[x1, y1, x2, y2]</bbox>` in 0..1000; boxes inside `<think>` only ground reasoning.
 * - Qwen2-VL: `<|box_start|>(x1,y1),(x2,y2)<|box_end|>` in 0..1000, label in `<|object_ref_start|>`.
 * - Gemini: JSON `[{"box_2d":[ymin,xmin,ymax,xmax],"label":"..."}]` or `{"point":[y,x]}` in 0..1000.
 */
/** The scale a model's numbers are in. Fractions (all values <= 1) are always read as fractions. */
sealed interface CoordSpace {
    /** Qwen2-VL, UGround, Xiaomi-Lens: 0..1000 of the image, x first. */
    data object Thousand : CoordSpace
    /**
     * Gemini: 0..1000 of the image, y first ([ymin, xmin, ymax, xmax], points [y, x]): the order it
     * was trained on. Asked for x first, it often answers y first anyway and the arrow lands on
     * the mirror place, so TUC asks and reads in its own order.
     */
    data object ThousandYX : CoordSpace
    /** Claude: absolute pixels of the image as sent (it does poorly with 0..1000). */
    data class Pixels(val width: Int, val height: Int) : CoordSpace
}

object GroundingParser {

    private val TAG = Regex("""\[(ARROW|POINT|TAP|CIRCLE|RING|BOX|UNDERLINE|WRONG|RIGHT|TICK|FIND)\s*:\s*([^\]]+)]""", RegexOption.IGNORE_CASE)
    private val THINK = Regex("""<think>.*?</think>""", RegexOption.DOT_MATCHES_ALL)
    private val LENS_BOX = Regex("""<bbox>\s*\[\s*([-\d.]+)\s*,\s*([-\d.]+)\s*,\s*([-\d.]+)\s*,\s*([-\d.]+)\s*]\s*</bbox>""")
    private val QWEN_REF = Regex("""(?:<\|object_ref_start\|>(.*?)<\|object_ref_end\|>)?\s*<\|box_start\|>\s*\(\s*([-\d.]+)\s*,\s*([-\d.]+)\s*\)\s*,\s*\(\s*([-\d.]+)\s*,\s*([-\d.]+)\s*\)\s*<\|box_end\|>""")
    private val UGROUND_POINT = Regex("""^\s*\(?\s*([-\d.]+)\s*,\s*([-\d.]+)\s*\)?\s*$""")
    private val QUOTED = Regex("""^["“”'‘’`](.+?)["“”'‘’`]$""")
    private val NUMBERS = Regex("""^(-?\d*\.?\d+)\s*,\s*(-?\d*\.?\d+)(?:\s*,\s*(-?\d*\.?\d+)\s*,\s*(-?\d*\.?\d+))?\s*(?::\s*(.*))?$""")
    private val ELEMENT_ID = Regex("""^#?(\d{1,4})$""")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Every mark found in [reply], in the order they appear. */
    fun parse(reply: String, space: CoordSpace = CoordSpace.Thousand): List<RawMark> {
        val answer = THINK.replace(reply, " ")
        val tags = TAG.findAll(answer).mapNotNull { tag(it.groupValues[1], it.groupValues[2], space) }.toList()
        if (tags.isNotEmpty()) return tags
        val boxes = lensBoxes(answer, space) + qwenBoxes(answer, space)
        if (boxes.isNotEmpty()) return boxes
        geminiJson(answer, space).takeIf { it.isNotEmpty() }?.let { return it }
        return listOfNotNull(ugroundPoint(answer, space))
    }

    /** A grounding model's answer for one description: the first point or box it gave. */
    fun parsePoint(reply: String, space: CoordSpace = CoordSpace.Thousand): NormRect? {
        val mark = parse(reply, space).firstOrNull() ?: return null
        return (mark.target as? MarkTarget.Place)?.rect
    }

    /** What may be spoken: no tags, no boxes, no thinking, no JSON (Nus: never say a tag out loud). */
    fun speakable(reply: String): String = THINK.replace(reply, " ")
        .replace(TAG, "")
        .replace(LENS_BOX, "")
        .replace(Regex("""<mask>.*?</mask>"""), "")
        .replace(Regex("""<\|[a-z_]+\|>"""), "")
        .replace(Regex("""```(?:json)?[\s\S]*?```"""), "")
        .replace(Regex("""\s+([.,!?;:])"""), "$1")
        .replace(Regex("""[ \t]+"""), " ")
        .trim()

    private fun tag(kind: String, bodyRaw: String, space: CoordSpace): RawMark? {
        val k = kind.uppercase()
        val body = bodyRaw.trim()
        if (k == "FIND") return RawMark(MarkShape.ARROW, MarkTarget.Describe(unquote(body)), unquote(body))
        val shape = MarkShape.parse(k) ?: return null
        if (shape == MarkShape.WRONG) {
            val parts = body.split("=", limit = 2)
            val t = target(parts[0], space) ?: return null
            return RawMark(shape, t, labelOf(t), note = parts.getOrNull(1)?.trim()?.let(::unquote)?.take(28) ?: "")
        }
        if (body.contains("->")) {
            val (a, b) = body.split("->", limit = 2)
            val from = target(a, space) ?: return null
            val to = target(b, space) ?: return null
            return RawMark(MarkShape.LINK, from, labelOf(from), to = to)
        }
        val t = target(body, space) ?: return null
        return RawMark(shape, t, labelOf(t))
    }

    /** `"words"` | `12` | `x,y[:label]` | `l,t,r,b[:label]` | free text. */
    fun target(raw: String, space: CoordSpace = CoordSpace.Thousand): MarkTarget? {
        val b = raw.trim()
        if (b.isEmpty()) return null
        QUOTED.matchEntire(b)?.let { return MarkTarget.Words(it.groupValues[1].trim()) }
        ELEMENT_ID.matchEntire(b)?.let { return MarkTarget.ElementId(it.groupValues[1].toInt()) }
        NUMBERS.matchEntire(b)?.let { m ->
            val v = xFirst(m.groupValues.subList(1, 5).filter { it.isNotEmpty() }.map { it.toFloat() }, space)
            val label = m.groupValues[5].trim()
            val (sx, sy) = scaleOf(v, space)
            val rect = if (v.size == 2) NormRect.point(v[0] / sx, v[1] / sy)
            else NormRect.ltrb(v[0] / sx, v[1] / sy, v[2] / sx, v[3] / sy)
            return MarkTarget.Place(rect, label)
        }
        return MarkTarget.Words(b)
    }

    private fun lensBoxes(answer: String, space: CoordSpace) = LENS_BOX.findAll(answer).map { m ->
        val v = (1..4).map { m.groupValues[it].toFloat() }
        RawMark(MarkShape.BOX, MarkTarget.Place(box(v, space), ""))
    }.toList()

    private fun qwenBoxes(answer: String, space: CoordSpace) = QWEN_REF.findAll(answer).map { m ->
        val v = (2..5).map { m.groupValues[it].toFloat() }
        val label = m.groupValues[1].trim()
        RawMark(MarkShape.BOX, MarkTarget.Place(box(v, space), label), label)
    }.toList()

    private fun geminiJson(answer: String, space: CoordSpace): List<RawMark> {
        val start = answer.indexOfFirst { it == '[' || it == '{' }
        if (start < 0) return emptyList()
        val end = maxOf(answer.lastIndexOf(']'), answer.lastIndexOf('}'))
        if (end <= start) return emptyList()
        val root = runCatching { json.parseToJsonElement(answer.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        val items = when (root) { is JsonArray -> root.toList(); is JsonObject -> listOf(root); else -> emptyList() }
        return items.mapNotNull { geminiItem(it, space) }
    }

    private fun geminiItem(e: JsonElement, space: CoordSpace): RawMark? {
        val o = e as? JsonObject ?: return null
        val label = (o["label"] ?: o["name"])?.jsonPrimitive?.contentOrNull ?: ""
        nums(o["box_2d"])?.takeIf { it.size == 4 }?.let { (ymin, xmin, ymax, xmax) ->
            return RawMark(MarkShape.BOX, MarkTarget.Place(box(listOf(xmin, ymin, xmax, ymax), space), label), label)
        }
        nums(o["box"])?.takeIf { it.size == 4 }?.let { v ->
            return RawMark(MarkShape.BOX, MarkTarget.Place(box(xFirst(v, space), space), label), label)
        }
        nums(o["point"])?.takeIf { it.size == 2 }?.let { (y, x) ->
            val (sx, sy) = scaleOf(listOf(x, y), space)
            return RawMark(MarkShape.ARROW, MarkTarget.Place(NormRect.point(x / sx, y / sy), label), label)
        }
        return null
    }

    fun nums(e: JsonElement?): List<Float>? =
        (e as? JsonArray)?.map { it.jsonPrimitive.floatOrNull ?: return null }

    private fun ugroundPoint(answer: String, space: CoordSpace): RawMark? {
        val m = UGROUND_POINT.matchEntire(answer.trim()) ?: return null
        val v = xFirst(listOf(m.groupValues[1].toFloat(), m.groupValues[2].toFloat()), space)
        val (sx, sy) = scaleOf(v, space)
        return RawMark(MarkShape.ARROW, MarkTarget.Place(NormRect.point(v[0] / sx, v[1] / sy), ""))
    }

    /** Numbers as the model gave them, reordered to x first: (y, x) or (ymin, xmin, ymax, xmax) in [CoordSpace.ThousandYX]. */
    fun xFirst(v: List<Float>, space: CoordSpace): List<Float> = when {
        space != CoordSpace.ThousandYX -> v
        v.size == 2 -> listOf(v[1], v[0])
        v.size == 4 -> listOf(v[1], v[0], v[3], v[2])
        else -> v
    }

    /** [v] is x1, y1, x2, y2 in the model's scale. */
    fun box(v: List<Float>, space: CoordSpace): NormRect {
        val (sx, sy) = scaleOf(v, space)
        return NormRect.ltrb(v[0] / sx, v[1] / sy, v[2] / sx, v[3] / sy)
    }

    /** Divisors for x and y: fractions stay fractions, else the model's own scale. */
    private fun scaleOf(v: List<Float>, space: CoordSpace): Pair<Float, Float> = when {
        v.all { it in 0f..1f } -> 1f to 1f
        space is CoordSpace.Pixels -> space.width.toFloat() to space.height.toFloat()
        else -> 1000f to 1000f
    }

    private fun unquote(s: String) = QUOTED.matchEntire(s.trim())?.groupValues?.get(1)?.trim() ?: s.trim()

    private fun labelOf(t: MarkTarget) = when (t) {
        is MarkTarget.Words -> t.text
        is MarkTarget.Place -> t.label
        is MarkTarget.Describe -> t.description
        is MarkTarget.ElementId -> ""
    }
}

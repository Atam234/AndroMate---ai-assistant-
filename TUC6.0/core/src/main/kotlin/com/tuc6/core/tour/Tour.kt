package com.tuc6.core.tour

import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.grounding.GroundingParser
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.Lexicon
import com.tuc6.core.snap.TextMatch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs
import kotlin.math.hypot

/**
 * One thing in view during "isa-isahin". [rect] is in the pixels of the frame it was found in;
 * [detection] is the on-device class it was matched with, which is how it is followed when the
 * camera moves.
 */
data class TourItem(
    val rect: Rect,
    val label: String,
    val info: String = "",
    val certainty: Certainty = Certainty.CONFIRMED,
    val detection: String? = null,
)

/**
 * "Isa-isahin mo": every distinct thing in view, pointed at one by one. The phone's own detector
 * finds what it knows at once (DeepCamera: detect locally first); the AI names everything and says
 * a line about each; the two lists are merged so each AI box sits on a real detection where there
 * is one. Without an AI (no key, no quota, no internet) the detections alone still make a tour.
 */
object Inventory {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }

    /** The AI's list: `[{"box_2d"|"box"|"point"|"id": ..., "label": "...", "info": "..."}]`. */
    fun parse(reply: String, space: CoordSpace, frame: Frame): List<TourItem> {
        val start = reply.indexOf('[')
        val end = reply.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val root = runCatching { json.parseToJsonElement(reply.substring(start, end + 1)) }.getOrNull() as? JsonArray ?: return emptyList()
        return root.mapNotNull { item(it, space, frame) }
    }

    private fun item(e: JsonElement, space: CoordSpace, frame: Frame): TourItem? {
        val o = e as? JsonObject ?: return null
        val label = str(o, "label").ifBlank { str(o, "name") }.ifBlank { return null }
        val info = str(o, "info").ifBlank { str(o, "description") }
        (o["id"] as? JsonPrimitive)?.intOrNull?.let { id ->
            frame.elements.firstOrNull { it.id == id }?.let { return TourItem(it.bounds, label, info, Certainty.CONFIRMED, it.detectionName()) }
        }
        val box = GroundingParser.nums(o["box_2d"])?.takeIf { it.size == 4 }?.let { (ymin, xmin, ymax, xmax) -> listOf(xmin, ymin, xmax, ymax) }
            ?: GroundingParser.nums(o["box"])?.takeIf { it.size == 4 }?.let { GroundingParser.xFirst(it, space) }
        if (box != null) {
            val r = GroundingParser.box(box, space).toPixels(frame.width, frame.height).clampTo(frame.bounds)
            return if (r.w >= 4f && r.h >= 4f) TourItem(r, label, info, Certainty.APPROXIMATE) else null
        }
        val p = GroundingParser.nums(o["point"])?.takeIf { it.size == 2 } ?: return null
        val (sx, sy) = if (space is CoordSpace.Pixels) space.width.toFloat() to space.height.toFloat() else 1000f to 1000f
        val (x, y) = if (space == CoordSpace.Thousand || space is CoordSpace.Pixels) p[0] to p[1] else p[1] to p[0]
        val half = minOf(frame.width, frame.height) * 0.05f
        return TourItem(Rect.around(com.tuc6.core.model.Pt(x / sx * frame.width, y / sy * frame.height), half).clampTo(frame.bounds), label, info, Certainty.APPROXIMATE)
    }

    /** What the phone's detector found, as a tour of its own (Tagalog names, no AI). */
    fun fromDetections(frame: Frame, minConfidence: Float = 0.4f): List<TourItem> =
        frame.elements.filter { it.kind == UiElement.Kind.OBJECT && it.confidence >= minConfidence }
            .map { TourItem(it.bounds, Lexicon.tagalog(it.text), "", Certainty.CONFIRMED, it.text) }

    /**
     * The AI's things, each moved onto the detection under it (the same thing seen by the phone),
     * plus sure detections the AI left out. Then in reading order, so the numbers sweep the view.
     */
    fun merge(fromAi: List<TourItem>, frame: Frame, max: Int = 12): List<TourItem> {
        val detections = frame.elements.filter { it.kind == UiElement.Kind.OBJECT }
        // Anything the phone reports can anchor an AI box: objects first, then controls and lines of text.
        val anchors = frame.elements.filter { it.kind != UiElement.Kind.OCR_WORD }
        val taken = mutableSetOf<Int>()
        val placed = fromAi.map { item ->
            if (item.certainty == Certainty.CONFIRMED) {
                frame.elements.firstOrNull { it.bounds == item.rect }?.let { taken += it.id }
                return@map item
            }
            val best = anchors.filter { it.id !in taken }
                .maxWithOrNull(compareBy<UiElement> { it.bounds.iou(item.rect) }.thenBy { it.kind == UiElement.Kind.OBJECT })
            if (best != null && best.bounds.iou(item.rect) >= 0.45f) {
                taken += best.id
                item.copy(rect = best.bounds, certainty = Certainty.CONFIRMED, detection = best.detectionName())
            } else item
        }
        val extra = detections.filter { d ->
            d.id !in taken && d.confidence >= 0.55f &&
                placed.none { it.rect.iou(d.bounds) > 0.2f || it.rect.contains(d.bounds.center) }
        }.map { TourItem(it.bounds, Lexicon.tagalog(it.text), "", Certainty.CONFIRMED, it.text) }
        return order(dedupe(placed + extra)).take(max)
    }

    /** Top to bottom in bands, left to right in each: the way a finger would go over the view. */
    fun order(items: List<TourItem>): List<TourItem> {
        if (items.isEmpty()) return items
        val band = (items.maxOf { it.rect.bottom } - items.minOf { it.rect.y }).coerceAtLeast(1f) / 4f
        return items.sortedWith(compareBy<TourItem> { (it.rect.center.y / band).toInt() }.thenBy { it.rect.center.x })
    }

    private fun dedupe(items: List<TourItem>): List<TourItem> {
        val out = mutableListOf<TourItem>()
        for (i in items) if (out.none { it.rect.iou(i.rect) > 0.7f }) out += i
        return out
    }

    private fun UiElement.detectionName() = if (kind == UiElement.Kind.OBJECT) text else null

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}

/** Where a tour is: which item is being pointed at. */
class Tour(items: List<TourItem>) {
    var items: List<TourItem> = items
        private set
    var index = 0
        private set
    val current: TourItem? get() = items.getOrNull(index)
    val size: Int get() = items.size
    val atEnd: Boolean get() = index >= items.lastIndex

    fun next(): Boolean { if (atEnd) return false; index++; return true }
    fun previous(): Boolean { if (index == 0) return false; index--; return true }
    fun jump(i: Int) { if (i in items.indices) index = i }

    /** The items moved by tracking; the order and the current item stay. */
    fun move(moved: List<TourItem>) { if (moved.size == items.size) items = moved }

    /** What TUC says for the current item: "Dalawa: tasa. Lalagyan ng kape." */
    fun speech(): String {
        val it = current ?: return ""
        val n = NUMBERS.getOrNull(index) ?: "${index + 1}"
        return "$n: ${it.label}." + if (it.info.isNotBlank()) " ${it.info}" else ""
    }

    companion object {
        val NUMBERS = listOf("Isa", "Dalawa", "Tatlo", "Apat", "Lima", "Anim", "Pito", "Walo", "Siyam", "Sampu", "Labing-isa", "Labindalawa", "Labintatlo", "Labing-apat", "Labinlima")
    }
}

/** Words that ask for a tour, and the words that steer one. */
object TourIntent {
    enum class Command { NEXT, PREVIOUS, REPEAT, STOP }

    private val ASK = listOf(
        "isa isahin", "isaisahin", "isa isa", "isa-isahin", "isa-isa", "ano ano", "anu ano", "ano-ano", "anu-ano", "ano ang mga ito", "ano ang mga yan",
        "ano ang mga nakikita", "ano ang nakikita mo", "anong nakikita mo", "ano nakikita mo", "lahat ng nakikita", "ilista", "isa isang ituro", "isa isang ipakita",
        "what do you see", "what can you see", "list everything", "list all", "one by one", "everything you see", "what is in front", "what's in front", "describe everything",
    ).map(TextMatch::normalize)

    fun asksForTour(text: String): Boolean {
        val t = TextMatch.normalize(text)
        return ASK.any { it.isNotBlank() && (t == it || t.startsWith("$it ") || t.contains(" $it") || t.contains("$it ")) }
    }

    /** A steering word while a tour runs, or null. */
    fun command(text: String): Command? = when (TextMatch.normalize(text).removePrefix("jarvis ").trim()) {
        "susunod", "sunod", "next", "tuloy", "ituloy", "skip", "lampas", "lampasan" -> Command.NEXT
        "balik", "bumalik", "nakaraan", "back", "previous", "prev" -> Command.PREVIOUS
        "ulit", "ulitin", "isa pa", "again", "repeat", "ano ulit" -> Command.REPEAT
        "tigil", "itigil", "tama na", "hinto", "huminto", "stop", "tapos na", "ok na" -> Command.STOP
        else -> null
    }
}

/**
 * Keeps tour marks on their things as the camera moves. Each item that was matched with a
 * detection follows the nearest detection of the same class; the items with no detection move by
 * the median shift of the ones that did, so the whole set slides together.
 */
object TourTracker {
    fun follow(items: List<TourItem>, detections: List<UiElement>): List<TourItem> {
        if (items.isEmpty() || detections.isEmpty()) return items
        val used = mutableSetOf<Int>()
        val shifts = mutableListOf<Pair<Float, Float>>()
        val moved = items.map { item ->
            val cls = item.detection ?: return@map null
            val reach = hypot(item.rect.w, item.rect.h).coerceAtLeast(40f)
            val best = detections.filter { it.id !in used && it.text.equals(cls, ignoreCase = true) }
                .minByOrNull { dist(it.bounds, item.rect) }
                ?.takeIf { dist(it.bounds, item.rect) <= reach }
                ?: return@map null
            used += best.id
            shifts += (best.bounds.center.x - item.rect.center.x) to (best.bounds.center.y - item.rect.center.y)
            item.copy(rect = best.bounds)
        }
        val dx = median(shifts.map { it.first })
        val dy = median(shifts.map { it.second })
        return items.mapIndexed { i, item ->
            moved[i] ?: if (shifts.isEmpty() || (abs(dx) < 1f && abs(dy) < 1f)) item
            else item.copy(rect = Rect(item.rect.x + dx, item.rect.y + dy, item.rect.w, item.rect.h))
        }
    }

    private fun dist(a: Rect, b: Rect) = hypot(a.center.x - b.center.x, a.center.y - b.center.y)

    private fun median(v: List<Float>): Float = if (v.isEmpty()) 0f else v.sorted()[v.size / 2]
}

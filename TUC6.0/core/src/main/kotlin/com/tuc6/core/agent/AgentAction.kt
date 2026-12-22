package com.tuc6.core.agent

import com.tuc6.core.grounding.CoordSpace
import com.tuc6.core.llm.JsonTools
import com.tuc6.core.model.Frame
import com.tuc6.core.model.Pt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/** What the agent touches: a numbered element of the frame, or a point in the frame's coordinates. */
sealed class Target {
    data class Element(val id: Int) : Target()
    data class Point(val x: Float, val y: Float) : Target()

    /** The point in frame pixels, or null when the element is not on this frame. */
    fun resolve(frame: Frame): Pt? = when (this) {
        is Element -> frame.elements.firstOrNull { it.id == id }?.bounds?.center
        is Point -> Pt(x, y)
    }
}

enum class Direction { UP, DOWN, LEFT, RIGHT }

/** Phone switches the agent can flip directly (with Shizuku), instead of finding them in Settings. */
enum class Toggle { WIFI, BLUETOOTH, MOBILE_DATA, AIRPLANE, DND, ROTATION, LOCATION, DARK_MODE, BATTERY_SAVER, NFC, AUTO_BRIGHTNESS }

/** One thing the agent does. Kept small and typed: the model never gets a free shell. */
sealed class AgentAction {
    data class Tap(val target: Target) : AgentAction()
    data class LongPress(val target: Target) : AgentAction()
    /** [target] null types into the focused field. [enter] presses the keyboard's action key after. */
    data class Type(val target: Target?, val text: String, val enter: Boolean) : AgentAction()
    /** Scroll the content: DOWN shows what is further down. */
    data class Scroll(val direction: Direction) : AgentAction()
    data object Back : AgentAction()
    data object Home : AgentAction()
    data object Recents : AgentAction()
    data object Notifications : AgentAction()
    data class OpenApp(val name: String) : AgentAction()
    data class OpenUrl(val url: String) : AgentAction()
    data class Setting(val toggle: Toggle, val on: Boolean) : AgentAction()
    data class Brightness(val percent: Int) : AgentAction()
    data class Volume(val percent: Int) : AgentAction()
    data class Wait(val seconds: Int) : AgentAction()
    /** Show the user where something is, without touching it. Ends the order like [Done]. */
    data class Point(val target: Target) : AgentAction()
    /** The goal is reached (or cannot be): [AgentStep.say] is the final message. */
    data object Done : AgentAction()
    /** The agent needs the user to choose or do something (log in, pick one): [AgentStep.say] is the question. */
    data object Ask : AgentAction()
    /** The model wants the screenshot before it decides (a step sent as text only). */
    data object Look : AgentAction()

    /** The action name as the model writes it, for logs and the history sent back. */
    val verb: String get() = when (this) {
        is Tap -> "tap"; is LongPress -> "long_press"; is Type -> "type"; is Scroll -> "scroll"
        Back -> "back"; Home -> "home"; Recents -> "recents"; Notifications -> "notifications"
        is OpenApp -> "open_app"; is OpenUrl -> "open_url"; is Setting -> "setting"
        is Brightness -> "brightness"; is Volume -> "volume"; is Wait -> "wait"; is Point -> "point"; Done -> "done"; Ask -> "ask"; Look -> "look"
    }
}

/** One reply of the model: the action, a short line for the user, and whether it asked to be confirmed. */
data class AgentStep(val action: AgentAction, val say: String, val risky: Boolean)

/** Reads the model's one JSON object. Tolerates code fences, prose around it and field name variants. */
object AgentParser {
    fun parse(reply: String, space: CoordSpace, frame: Frame): AgentStep {
        val obj = firstObject(reply) ?: throw IllegalArgumentException("no JSON action in reply: ${reply.take(120)}")
        val verb = str(obj, "action").lowercase().replace('-', '_').replace(' ', '_')
        val say = str(obj, "say").ifBlank { str(obj, "message") }
        val risky = bool(obj, "risky") ?: false
        val action = when (verb) {
            "tap", "click", "press" -> AgentAction.Tap(target(obj, space, frame) ?: missing(verb))
            "long_press", "longpress", "hold" -> AgentAction.LongPress(target(obj, space, frame) ?: missing(verb))
            "type", "input", "write" -> AgentAction.Type(target(obj, space, frame), str(obj, "text"), bool(obj, "enter") ?: false)
            "scroll" -> AgentAction.Scroll(direction(str(obj, "direction")))
            // A swipe names the way of the finger: swiping up shows what is further down.
            "swipe" -> AgentAction.Scroll(direction(str(obj, "direction")).opposite())
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "recents", "recent_apps" -> AgentAction.Recents
            "notifications" -> AgentAction.Notifications
            "open_app", "launch" -> AgentAction.OpenApp(str(obj, "app").ifBlank { str(obj, "name") }.ifBlank { missing(verb) })
            "open_url", "url" -> AgentAction.OpenUrl(str(obj, "url").ifBlank { missing(verb) })
            "setting", "toggle" -> AgentAction.Setting(toggle(str(obj, "name")), bool(obj, "on") ?: true)
            "brightness" -> AgentAction.Brightness(int(obj, "level").coerceIn(0, 100))
            "volume" -> AgentAction.Volume(int(obj, "level").coerceIn(0, 100))
            "wait" -> AgentAction.Wait(int(obj, "seconds").coerceIn(1, 10))
            "point", "show", "point_at", "highlight" -> AgentAction.Point(target(obj, space, frame) ?: missing(verb))
            "done", "finish", "answer" -> AgentAction.Done
            "ask", "ask_user" -> AgentAction.Ask
            "look", "screenshot", "see" -> AgentAction.Look
            else -> throw IllegalArgumentException("unknown action \"$verb\"")
        }
        return AgentStep(action, say, risky)
    }

    /**
     * One action, or a planned run as a JSON array. Actions after the first must not aim at an
     * element of this screen (it will have changed); the run is cut at the first one that does.
     */
    fun parseMany(reply: String, space: CoordSpace, frame: Frame): List<AgentStep> {
        val arrayAt = reply.indexOf('[')
        val objectAt = reply.indexOf('{')
        if (arrayAt < 0 || (objectAt in 0 until arrayAt)) return listOf(parse(reply, space, frame))
        val array = runCatching { JsonTools.json.parseToJsonElement(reply.substring(arrayAt, reply.lastIndexOf(']') + 1)) as? kotlinx.serialization.json.JsonArray }.getOrNull()
            ?: return listOf(parse(reply, space, frame))
        val steps = array.filterIsInstance<JsonObject>().take(MAX_RUN).map { parse(it.toString(), space, frame) }
        if (steps.isEmpty()) throw IllegalArgumentException("empty action list")
        val rest = steps.drop(1).takeWhile { it.action.followUp() }
        return listOf(steps.first()) + rest
    }

    /** Safe to do after the first action without a new look: needs no element of the old screen. */
    private fun AgentAction.followUp() = when (this) {
        is AgentAction.Type -> target == null
        is AgentAction.Scroll, AgentAction.Back, AgentAction.Home, is AgentAction.Wait, is AgentAction.OpenApp,
        is AgentAction.Setting, is AgentAction.Brightness, is AgentAction.Volume -> true
        else -> false
    }

    private const val MAX_RUN = 3

    private fun missing(verb: String): Nothing = throw IllegalArgumentException("\"$verb\" is missing its target")

    /** "id" wins over x/y; x/y are in the scale the element boxes were sent in. */
    private fun target(o: JsonObject, space: CoordSpace, frame: Frame): Target? {
        val id = (o["id"] as? JsonPrimitive)?.intOrNull ?: (o["element"] as? JsonPrimitive)?.intOrNull
        if (id != null) return Target.Element(id)
        val x = (o["x"] as? JsonPrimitive)?.floatOrNull ?: return null
        val y = (o["y"] as? JsonPrimitive)?.floatOrNull ?: return null
        return if (space is CoordSpace.Pixels) Target.Point(x, y)
        else Target.Point(x / 1000f * frame.width, y / 1000f * frame.height)
    }

    /** A missing or unknown direction is an error the model hears about, never quietly "down". */
    private fun direction(s: String) = when (s.lowercase().trim().replace("-", "")) {
        "up", "pataas", "top" -> Direction.UP
        "down", "pababa", "bottom" -> Direction.DOWN
        "left", "pakaliwa" -> Direction.LEFT
        "right", "pakanan" -> Direction.RIGHT
        else -> throw IllegalArgumentException("scroll needs \"direction\": up, down, left or right")
    }

    private fun toggle(s: String): Toggle = when (s.lowercase().replace('-', '_').replace(' ', '_')) {
        "wifi", "wi_fi" -> Toggle.WIFI
        "bluetooth", "bt" -> Toggle.BLUETOOTH
        "mobile_data", "data" -> Toggle.MOBILE_DATA
        "airplane", "airplane_mode", "flight_mode" -> Toggle.AIRPLANE
        "dnd", "do_not_disturb" -> Toggle.DND
        "rotation", "auto_rotate" -> Toggle.ROTATION
        "location", "gps" -> Toggle.LOCATION
        "dark_mode", "night_mode", "dark_theme" -> Toggle.DARK_MODE
        "battery_saver", "power_saving", "power_saver", "low_power" -> Toggle.BATTERY_SAVER
        "nfc" -> Toggle.NFC
        "auto_brightness", "adaptive_brightness" -> Toggle.AUTO_BRIGHTNESS
        else -> throw IllegalArgumentException("unknown setting \"$s\"")
    }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun bool(o: JsonObject, k: String): Boolean? = (o[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.lowercase()?.let { s -> s == "true" || s == "yes" } }
    private fun int(o: JsonObject, k: String): Int = (o[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.floatOrNull?.toInt() } ?: 50

    /** The first balanced {...} in the text, parsed. */
    fun firstObject(text: String): JsonObject? {
        var start = text.indexOf('{')
        while (start >= 0) {
            var depth = 0
            var inStr = false
            var esc = false
            for (i in start until text.length) {
                val c = text[i]
                if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
                when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) {
                        runCatching { JsonTools.json.parseToJsonElement(text.substring(start, i + 1)) as? JsonObject }.getOrNull()?.let { return it }
                        break
                    }
                }
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }
}

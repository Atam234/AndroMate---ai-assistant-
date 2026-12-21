package com.tuc6.core.agent

import com.tuc6.core.model.Frame
import com.tuc6.core.model.Pt
import com.tuc6.core.model.UiElement
import com.tuc6.core.safety.Guard

/**
 * What the agent may do alone, what it asks first, and what it never does.
 *
 * - Never: type into password, PIN, OTP or card fields, or type anything that looks like a card
 *   number. The user does that part.
 * - Ask first: anything that sends, pays, buys, deletes, calls, posts or installs; cutting the
 *   phone's internet; leaving for a non-https link; and every step the model itself marks risky.
 */
object RiskPolicy {
    sealed class Verdict {
        data object Allow : Verdict()
        data class Confirm(val reason: String) : Verdict()
        data class Block(val reason: String) : Verdict()
    }

    private val CALL = Regex("""\b(call|dial|video call|voice call|tawag|tawagan|i-call|answer|sagutin)\b""", RegexOption.IGNORE_CASE)
    private val CARD = Regex("""\b(?:\d[ -]?){13,19}\b""")

    fun check(step: AgentStep, frame: Frame): Verdict {
        val a = step.action
        val el = elementOf(a, frame)
        if (a is AgentAction.Type) {
            if (el != null && (el.password || Guard.sensitive(el.text))) return Verdict.Block("this field is for a password, PIN or one-time code; please type it yourself")
            if (Guard.sensitive(a.text) || CARD.containsMatchIn(a.text)) return Verdict.Block("this looks like a password or a card number; please type it yourself")
        }
        val label = el?.text.orEmpty()
        return when {
            (a is AgentAction.Tap || a is AgentAction.LongPress) && Guard.irreversible(label) -> Verdict.Confirm("tap \"$label\"")
            (a is AgentAction.Tap || a is AgentAction.LongPress) && CALL.containsMatchIn(label) -> Verdict.Confirm("make a call (\"$label\")")
            a is AgentAction.Setting && cutsNetwork(a) -> Verdict.Confirm("${a.toggle.name.lowercase()} ${if (a.on) "ON" else "OFF"}: TUC may lose its internet")
            a is AgentAction.OpenUrl && !a.url.startsWith("https://") -> Verdict.Confirm("open ${a.url}")
            step.risky -> Verdict.Confirm(step.say.ifBlank { a.verb })
            else -> Verdict.Allow
        }
    }

    private fun cutsNetwork(a: AgentAction.Setting) =
        (a.toggle == Toggle.AIRPLANE && a.on) || (a.toggle in setOf(Toggle.WIFI, Toggle.MOBILE_DATA) && !a.on)

    /** The element the action lands on: by number, or the smallest one under the point. */
    fun elementOf(a: AgentAction, frame: Frame): UiElement? {
        val t = when (a) {
            is AgentAction.Tap -> a.target
            is AgentAction.LongPress -> a.target
            is AgentAction.Type -> a.target ?: return null
            else -> return null
        }
        return when (t) {
            is Target.Element -> frame.elements.firstOrNull { it.id == t.id }
            is Target.Point -> frame.elements.filter { it.bounds.contains(Pt(t.x, t.y)) }.minByOrNull { it.bounds.w * it.bounds.h }
        }
    }
}

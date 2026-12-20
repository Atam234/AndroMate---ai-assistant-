package com.tuc6.core.safety

import com.tuc6.core.model.UiElement

/**
 * TUC points; it never taps for you. Still, some targets deserve care (Nus fastpoint.js):
 * irreversible controls are never pointed at by the quick local path, only after the model
 * has looked, and sensitive fields never leave the phone as text.
 */
object Guard {
    private val IRREVERSIBLE = Regex(
        """\b(submit|pay|send|delete|purchase|buy|order|post|publish|confirm|remove|uninstall|erase|discard|sign|transfer|checkout|check out|reset|format|empty|ipadala|bayaran|burahin|tanggalin|bilhin)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val SENSITIVE = Regex(
        """pass(word|code|phrase)|\bpin\b|\botp\b|card ?(number|no)|\bcvv\b|\bcvc\b|\bssn\b|security code|routing|account number|one.time code""",
        RegexOption.IGNORE_CASE,
    )

    fun irreversible(label: String) = IRREVERSIBLE.containsMatchIn(label)
    fun sensitive(label: String) = SENSITIVE.containsMatchIn(label)

    /** The element as the model may read it: password and sensitive fields keep their place, not their text. */
    fun redact(e: UiElement): UiElement =
        if (e.password || (e.editable && sensitive(e.text))) e.copy(text = if (e.password) "(password field)" else "(private field)") else e
}

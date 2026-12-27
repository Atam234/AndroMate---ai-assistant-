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

    /**
     * [text] without the secrets in it: what follows "password ko ay", an OTP or PIN, a card number, a
     * key. The word itself stays, so "paano palitan ang password" is still a question. For whatever is
     * kept, noted down or handed on.
     */
    fun mask(text: String): String {
        if (text.none { it.isDigit() } && !SECRET_WORD.containsMatchIn(text)) return text
        return text.replace(KEY, HIDDEN).replace(CARD) { m -> if (m.value.count(Char::isDigit) in 13..19) HIDDEN else m.value }
            .replace(PHRASE) { it.groupValues[1] + HIDDEN }.replace(NAMED) { it.groupValues[1] + HIDDEN }.replace(CODE) { it.groupValues[1] + HIDDEN }
    }
    private const val HIDDEN = "•••"
    private const val SECRETS = "pass ?words?|pass ?codes?|passwd|pw|kontrasenyas|m?pin(?: ?(?:code|number))?|otp|cvv|cvc|(?:verification|security|one.time|login) code|api key|private key|secret key"
    private val SECRET_WORD = Regex("(?i)\\b(?:$SECRETS|seed phrase|recovery (?:phrase|code))\\b")
    private val KEY = Regex("\\b(?:AIza|AQ\\.|sk-|gh[pousr]_|xox[bap]-)[\\w.-]{10,}")
    private val CARD = Regex("(?<![\\d+])\\d(?:[ -]?\\d){12,18}(?!\\d)")
    private val PHRASE = Regex("(?i)((?:seed phrase|recovery (?:phrase|code))[^:=\\n]{0,30}(?:\\bis\\b|\\bay\\b|[:=])\\s*)[^\\n]+")
    /** "Password ko ay kuting", "password: kuting". */
    private val NAMED = Regex("(?i)(\\b(?:$SECRETS)\\b(?: [\\p{L}-]+){0,4}?(?: is| ay| ?[:=]) ?[\"“']?)(?!•)[^\\s\"”']+")
    /** "Password ko kuting123", "OTP 482913": something with a figure in it soon after the word. */
    private val CODE = Regex("(?i)(\\b(?:$SECRETS)\\b(?:[ ,]+[\\p{L}-]+){0,3}[ ,]+[\"“']?)(?=[^\\s,.;]*\\d)[^\\s\"”',;]{3,}")

    /** The element as the model may read it: password and sensitive fields keep their place, not their text. */
    fun redact(e: UiElement): UiElement =
        if (e.password || (e.editable && sensitive(e.text))) e.copy(text = if (e.password) "(password field)" else "(private field)") else e
}

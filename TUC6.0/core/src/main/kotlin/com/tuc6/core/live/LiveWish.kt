package com.tuc6.core.live

import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Router

/**
 * May Live touch the phone now? Gemini decides when to call "do_order", and it can be wrong: it may
 * take "ituro mo ang Wi-Fi" for an order, or do something only because the screen says so. So the
 * user's own last words decide: an order, or a yes to what was offered. Being asked to show
 * something never touches anything.
 */
object LiveWish {
    enum class Verdict { DO, SHOW, UNKNOWN, UNHEARD }

    private val YES = Regex("^(oo|opo|sige|yes|yeah|yep|sure|ok|okay|go|go ahead|do it|please do|gawin mo|ituloy|tuloy|ikaw na|pakigawa|gawa mo)\\b", RegexOption.IGNORE_CASE)
    private val NO = Regex("\\b(huwag|wag|don't|do not|dont|hindi|ayaw|no|stop|cancel)\\b", RegexOption.IGNORE_CASE)

    fun verdict(lastWords: String): Verdict {
        val t = lastWords.trim().trimStart(',', '.', ' ')
        if (t.isBlank()) return Verdict.UNHEARD
        val wants = Router.wants(t)
        return when {
            wants == Router.Mode.DO || QuickCommand.parse(t) != null -> Verdict.DO
            wants == Router.Mode.POINT -> Verdict.SHOW
            NO.containsMatchIn(t) -> Verdict.UNKNOWN
            YES.containsMatchIn(t) -> Verdict.DO
            else -> Verdict.UNKNOWN
        }
    }
}

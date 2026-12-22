package com.tuc6.core.agent

/** A plain yes or no, said to a question that is open. Anything longer or vaguer is neither: a yes can send, call or delete. */
object YesNo {
    private val YES = setOf(
        "oo", "opo", "oho", "oo nga", "oo sige", "opo sige", "sige", "sige na", "sige gawin mo", "oo gawin mo", "gawin mo", "gawin mo na", "ituloy mo", "ituloy", "tuloy mo", "tuloy mo na",
        "yes", "yes yes", "yes please", "yes do it", "yeah", "yep", "sure", "do it", "go ahead", "go", "ok", "okay", "ok sige", "okay sige", "confirm", "i confirm", "tama", "oo tama",
    )
    private val NO = setOf(
        "hindi", "hindi po", "hinde", "huwag", "wag", "huwag na", "wag na", "huwag muna", "wag muna", "ayoko", "ayaw ko", "ayaw", "no", "nope", "no no", "no thanks", "no thank you", "don't", "dont", "do not", "don't do it", "mali", "not now", "hindi na",
    )

    fun of(said: String): Boolean? {
        val t = said.lowercase().replace('’', '\'').replace(Regex("[^\\p{L}\\s'-]"), " ").replace(Regex("\\b(po|jarvis|please)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        return when { t in YES -> true; t in NO || Halt.parse(said) == Halt() -> false; else -> null }
    }
}

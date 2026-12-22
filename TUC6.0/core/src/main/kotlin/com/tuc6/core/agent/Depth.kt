package com.tuc6.core.agent

/** Which questions deserve a moment of thought. The rest are answered as quickly as the model can. */
object Depth {
    private val HARD = Regex(
        "\\b(bakit|why|paano|pano|how|explain|ipaliwanag|paliwanag|compare|ikumpara|pagkakaiba|difference|solve|solusyon|compute|kwentahin|kuwentahin|kalkulahin|calculate|" +
            "summari[sz]e|summary|buod|ibuod|translate|isalin|plan|plano|gawan|gumawa ng|write|sumulat|isulat|code|program|essay|dapat ba|should i|mas maganda|better|best|payo|advice|step by step)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun hard(question: String): Boolean = HARD.containsMatchIn(question) || question.trim().split(Regex("\\s+")).size >= 16
}

/** "Alisin ang arrow", "clear the arrows", "nakita ko na": the arrows may go now. */
object ArrowIntent {
    private val CLEAR = Regex(
        "^(alisin|tanggalin|burahin|linisin|itago|clear|remove|hide|dismiss|delete)( na)?( ang| the| yung| all| lahat ng| ang lahat ng)*( mga)? ?(arrows?|marks?|pointers?|turo|guhit|bilog|circles?|screen marks?)( na)?( sa screen)?$",
    )
    private val DONE = setOf("nakita ko na", "ayun nakita ko na", "found it", "i found it", "i see it", "got it", "okay na nakita ko na")

    fun clears(said: String): Boolean = QuickCommand.clean(said).let { CLEAR.matches(it) || it in DONE }
}

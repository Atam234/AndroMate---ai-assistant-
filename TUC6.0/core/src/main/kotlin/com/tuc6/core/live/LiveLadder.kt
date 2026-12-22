package com.tuc6.core.live

/**
 * Which model, and how much is asked of it. Models come and go, and each refuses something else;
 * instead of giving up, the next try asks for less, then turns to the next model. What worked is
 * kept for the next talk.
 */
class LiveLadder(private val models: List<String>, start: LiveWire.Level = LiveWire.Level.FULL) {
    enum class Why { REFUSED_SETUP, NO_SUCH_MODEL, USED_UP, WENT_SILENT, BAD_KEY, NETWORK }

    private var at = 0
    val model: String get() = models[at.coerceAtMost(models.size - 1)]
    var level = start; private set
    private var lost = 0
    var usedUp = false; private set

    /** This try did not work. True when there is another one to make ([waitMs] first). */
    fun next(why: Why): Boolean = when (why) {
        Why.BAD_KEY -> false
        Why.NETWORK -> ++lost <= MOST_LOST
        Why.REFUSED_SETUP -> if (level != LiveWire.Level.PLAIN) { level = LiveWire.Level.entries[level.ordinal + 1]; true } else nextModel()
        Why.USED_UP -> { usedUp = true; nextModel() }
        Why.NO_SUCH_MODEL, Why.WENT_SILENT -> nextModel()
    }

    private fun nextModel(): Boolean { if (at >= models.size - 1) return false; at++; level = LiveWire.Level.FULL; return true }

    /** The line is up and answers. */
    fun works() { lost = 0 }

    val waitMs: Long get() = if (lost == 0) 0L else (400L shl (lost - 1)).coerceAtMost(6_000L)

    companion object {
        private const val MOST_LOST = 6

        /** What a hang-up means. [code]: the WebSocket close code, or the HTTP status when it never opened (0: neither). */
        fun why(code: Int, reason: String, wasReady: Boolean): Why {
            val r = reason.lowercase()
            return when {
                "api key" in r || "api_key" in r || "unauthenticated" in r || code == 401 -> Why.BAD_KEY
                "quota" in r || "resource_exhausted" in r || "resource has been exhausted" in r || "rate limit" in r || "billing" in r || code == 429 -> Why.USED_UP
                "not found" in r || "is not supported for" in r || "no longer available" in r || code == 404 -> Why.NO_SUCH_MODEL
                code == 403 || "permission" in r -> Why.NO_SUCH_MODEL // a model this account may not use
                wasReady -> Why.NETWORK
                code == 1007 || code == 1008 || code == 1011 || code == 400 -> Why.REFUSED_SETUP
                else -> Why.NETWORK
            }
        }
    }
}

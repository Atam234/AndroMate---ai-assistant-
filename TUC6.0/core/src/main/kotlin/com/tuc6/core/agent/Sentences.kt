package com.tuc6.core.agent

/**
 * Cuts an answer that is still being written into whole sentences, so Jarvis starts speaking with
 * the first one instead of waiting for the last. The whole answer is spoken, however long, and
 * Markdown signs, pictures and source numbers are left out.
 */
class Sentences {
    private var said = 0

    /** The sentences that became complete since the last call; [done]: the answer is finished, the rest counts too. */
    fun next(answer: String, done: Boolean = false): List<String> {
        val text = answer.trimStart()
        val out = mutableListOf<String>()
        while (said < text.length) {
            val end = END.find(text, said)?.range?.last?.plus(1) ?: if (done) text.length else break
            plain(text.substring(said, end)).takeIf { t -> t.any { it.isLetterOrDigit() } }?.let { out += it }
            said = end
        }
        return out
    }

    private fun plain(s: String) = com.tuc6.core.web.Rich.plain(s.replace(MARKDOWN, ""))

    private companion object {
        /** A mark that ends a sentence with a space after it (not the dot in "6.8" or "Dr."), or a line's end. */
        val END = Regex("(?<!\\b(?:Mr|Ms|Mrs|Dr|St|vs|etc|No))(?<!\\b\\d)[.!?…]+[\"')*]*\\s+|\\n")
        val MARKDOWN = Regex("\\*\\*|`|^\\s*(?:[-*]|#{1,4}|\\d+\\.)\\s+", RegexOption.MULTILINE)
    }
}

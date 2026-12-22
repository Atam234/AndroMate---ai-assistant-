package com.tuc6.core.agent

/**
 * Cuts an answer that is still being written into whole sentences, so Jarvis starts speaking with
 * the first one instead of waiting for the last. Only the first paragraph is spoken, and Markdown
 * signs are left out.
 */
class Sentences {
    private var said = 0

    /** The sentences that became complete since the last call; [done]: the answer is finished, the rest counts too. */
    fun next(answer: String, done: Boolean = false): List<String> {
        val para = answer.trimStart().substringBefore("\n\n")
        val closed = done || "\n\n" in answer.trimStart()
        val out = mutableListOf<String>()
        while (said < para.length) {
            val end = END.find(para, said)?.range?.last?.plus(1) ?: if (closed) para.length else break
            plain(para.substring(said, end)).takeIf { it.isNotBlank() }?.let { out += it }
            said = end
        }
        return out
    }

    private fun plain(s: String) = s.replace(MARKDOWN, "").trim()

    private companion object {
        /** A mark that ends a sentence with a space after it (not the dot in "6.8" or "Dr."), or a line's end. */
        val END = Regex("(?<!\\b(?:Mr|Ms|Mrs|Dr|St|vs|etc|No))(?<!\\b\\d)[.!?…]+[\"')*]*\\s+|\\n")
        val MARKDOWN = Regex("\\*\\*|`|^\\s*(?:[-*]|#{1,4}|\\d+\\.)\\s+", RegexOption.MULTILINE)
    }
}

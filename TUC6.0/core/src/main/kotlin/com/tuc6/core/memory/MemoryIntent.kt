package com.tuc6.core.memory

/** What was said to Jarvis' memory itself; understood on the phone, without the AI. */
sealed class MemoryIntent {
    /** "Tandaan mo na si Ana ang kapatid ko." */
    data class Remember(val fact: String) : MemoryIntent()
    /** "Kalimutan mo si Ana." */
    data class Forget(val what: String) : MemoryIntent()
    /** "Kalimutan mo iyon", right after something was remembered. */
    data object ForgetLast : MemoryIntent()
    data object ForgetAll : MemoryIntent()
    /** "Ano ang naaalala mo tungkol sa akin?" */
    data object Tell : MemoryIntent()
    /** "Lagi mong lakasan ang boses mo", "bagalan mo ang pagsasalita mo": not a note for the AI but how the voice is from now on. Null: as it was. */
    data class Speak(val loud: Boolean? = null, val pace: Float? = null) : MemoryIntent()

    companion object {
        private const val HEY = "^(?:(?:hey|ok|okay|sige|jarvis|please|paki|pakiusap|oy|uy|(?:lagi|palagi)(?: mong)?)[, ]+)*"
        private const val YOU = "(?: ?(?:mo|nyo|ninyo|po|nga|lagi|palagi|din|rin|naman|muna|sana|ha|lang|to|ito))*"
        private val REMEMBER = listOf(
            Regex(HEY + "(?:paki-?)?(?:tandaan|tandaang|tatandaan|isaulo|alalahanin|itanim sa isip)$YOU(?:ng)?(?: (?:na|yung|iyong)\\b|[,:]| -)? *(.+)$", RegexOption.IGNORE_CASE),
            Regex(HEY + "(?:paki-?)?(?:i-?save|isave|ilagay|itago|isulat|idagdag|add|save|put|store|keep)(?: (?:mo|this|ito|po))* (?:sa|to|in|into) (?:(?:iyong|your|the) )?(?:memory|memorya|alaala|isip)(?: mo)?(?: (?:na|that|yung)\\b|[,:]| -)? *(.+)$", RegexOption.IGNORE_CASE),
            Regex(HEY + "(?:wag|huwag|'wag)(?: mo(?:ng)?)? (?:kalimutan|kakalimutan|makalimutan|makakalimutan)$YOU(?: (?:na|yung|iyong)\\b|[,:])? *(.+)$", RegexOption.IGNORE_CASE),
            Regex(HEY + "(?:(?:always )?remember|memorize|keep in mind|take note|note that|don'?t forget|do not forget)(?: (?:that|this)\\b)?[,:]? *(.+)$", RegexOption.IGNORE_CASE),
        )
        /** Something to be reminded of, or done, is no fact: "remember to call Ana", "tandaan mong tawagan si Ana mamaya". */
        private val LATER = Regex("^(?:to|me|when|if|what|how|where|who|kung (?:ano|saan|sino|kailan|paano)|ano|saan|sino)\\b|^(?:ang |yung |iyong )?(?:pinag-?usapan|napag-?usapan|sinabi ko|usapan)\\b|^(?:tawagan|bilhin|bumili|gawin|puntahan|kunin|i-?text|i-?message|ipadala)\\b", RegexOption.IGNORE_CASE)
        private val TELL = Regex(
            HEY + "(?:(?:ano|anu|ano-ano|anu-ano)(?: po| ba)*(?: ang| yung| ung)?(?: mga| lahat ng)*(?: bagay na)? (?:naaalala|naalala|natatandaan|tinatandaan|natandaan|alam)(?: mo| na| po)*(?: (?:tungkol|about|regarding)?(?: ?sa)? ?(?:akin|sakin|me))" +
                "|(?:ano|anu)(?: po| ba)*(?: ang| yung)?(?: nasa| laman ng| laman)?(?: sa)? (?:memory|memorya|alaala) mo.*|(?:naaalala|natatandaan) mo ba ako|(?:ipakita|pakita|basahin|sabihin)(?: mo)?(?: po| nga)?(?: sa akin)? (?:ang|yung) (?:memory|memorya|mga naaalala|mga natatandaan|naaalala)(?: mo)?.*" +
                "|what do you (?:remember|know)(?: about me)?|(?:show|tell|read)(?: me)? (?:your memory|what you (?:remember|know)(?: about me)?)|what(?:'s| is) in your memory|do you remember me)$",
            RegexOption.IGNORE_CASE,
        )
        private val ALL = Regex(
            HEY + "(?:(?:kalimutan|burahin|bura|alisin|tanggalin|linisin|i-?clear|clear|delete|erase|wipe|forget)(?: mo| na| po| nga)*(?: ang| yung| na)? (?:lahat|everything|all)\\b(?: (?:ng|na|of|that|the|ang))*(?: (?:mga|naaalala|natatandaan|alam|laman|nasa|memory|memorya|alaala|mo|you|remember|know|your|memories|tungkol|sa|akin|about|me|it|ng))*" +
                // "Linisin ang memory" alone is the phone's memory, and closes apps.
                "|(?:burahin|delete|erase|wipe|reset|i-?reset)(?: mo| na| po)*(?: ang| yung)? (?:(?:buong|iyong|your|whole|entire) )*(?:memory|memorya|alaala)(?: mo)?" +
                "|(?:linisin|i-?clear|clear)(?: mo| na| po)*(?: ang| yung)? (?:(?:buong|whole|entire) )?(?:your (?:memory|memories)|(?:memory|memorya|alaala) mo))$",
            RegexOption.IGNORE_CASE,
        )
        private val LAST = Regex(HEY + "(?:kalimutan|burahin|forget|delete|erase)(?: mo| na| po)* (?:'?yan|'?yun|'?yon|iyan|iyon|ito|that|this|that one|the last one|yung huli|ang huli)(?: na| po)?$", RegexOption.IGNORE_CASE)
        private val FORGET = listOf(
            Regex(HEY + "kalimutan(?: mo| na| po| nga)+(?: (?:tungkol (?:sa|kay)|ang|yung|na|si|kay|sina)\\b)* *(.+)$", RegexOption.IGNORE_CASE),
            Regex(HEY + "(?:burahin|alisin|tanggalin|delete|remove|erase)(?: mo| na| po)* (?:sa|from) (?:(?:your|the) )?(?:memory|memorya|alaala)(?: mo)?(?: (?:ang|yung|na|si|that|the|about)\\b)* *(.+)$", RegexOption.IGNORE_CASE),
            Regex(HEY + "(?:burahin|alisin|tanggalin|delete|remove|erase)(?: mo| na| po)*(?: (?:ang|yung|si|the)\\b)* *(.+?) (?:sa|from|in) (?:(?:your|the) )?(?:memory|memorya|alaala)(?: mo)?$", RegexOption.IGNORE_CASE),
            Regex(HEY + "forget (?:that|about|what i said about|everything about|the fact that) (.+)$", RegexOption.IGNORE_CASE),
        )
        /** "Kalimutan mo na" is "never mind"; these are not names of anything remembered. */
        private val NOTHING = Regex("^(?:it|na|yan|yun|lang|muna|na lang|na yan|na yun|po|about it)?$", RegexOption.IGNORE_CASE)

        private val ALWAYS = Regex("\\b(?:lagi|palagi|always|mula ngayon|simula ngayon|from now on|sa susunod|every time|tuwing)\\b", RegexOption.IGNORE_CASE)
        private val VOICE = Regex("\\b(?:boses|pagsasalita|pananalita|magsalita|magsasalita|speak|talk|voice|speech)\\b", RegexOption.IGNORE_CASE)
        private fun speak(t: String): Speak? {
            if (t.split(' ').size > 12 || !VOICE.containsMatchIn(t)) return null
            fun has(r: String) = Regex("\\b(?:$r)", RegexOption.IGNORE_CASE).containsMatchIn(t)
            val no = has("huwag|wag|don'?t|do not|stop|hindi na")
            // Once is the volume, which has its own order; "always" is how he speaks.
            val loud = if (!ALWAYS.containsMatchIn(t) && !no) null else if (has("lakas|malakas|louder|loud")) !no else if (has("hina|mahina|softer|quieter|normal na lakas")) no else null
            val pace = if (has("bagal|mabagal|dahan|slow")) (if (no) 1f else 0.8f) else if (has("bilis|mabilis|fast|quick")) (if (no) 1f else if (has("normal")) 1f else 1.25f) else if (has("normal") && loud == null) 1f else null
            return if (loud == null && pace == null) null else Speak(loud, pace)
        }

        /** The person asked for something to be remembered, whatever it is. */
        fun asks(said: String) = Regex("(?i)\\b(?:tandaan|tandaang|tatandaan|alalahanin|kalimutan|isaulo|remember|memorize|i-?save|keep in mind|memory|memorya)\\b").containsMatchIn(said)

        fun parse(said: String): MemoryIntent? {
            val t = said.replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?').trim()
            if (t.isEmpty()) return null
            if (TELL.matches(t)) return Tell
            if (ALL.matches(t)) return ForgetAll
            if (LAST.matches(t)) return ForgetLast
            speak(t)?.let { return it }
            for (r in FORGET) r.find(t)?.groupValues?.get(1)?.trim()?.let { what -> return if (NOTHING.matches(what)) null else Forget(what) }
            for (r in REMEMBER) r.find(t)?.groupValues?.get(1)?.trim()?.let { fact ->
                if (LATER.containsMatchIn(fact) || fact.split(' ').size < 2) return null // for the AI to make sense of
                return Remember(fact)
            }
            return null
        }
    }
}

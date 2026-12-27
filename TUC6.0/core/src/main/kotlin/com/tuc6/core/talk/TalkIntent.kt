package com.tuc6.core.talk

/** What was said about the conversations with Jarvis themselves; understood on the phone, without the AI. */
sealed class TalkIntent {
    /** "Bagong chat." [carry]: what was talked about goes along ("pero ituloy ang pinag-usapan natin"). */
    data class New(val carry: Boolean = false) : TalkIntent()
    /** "Ipakita ang mga dati nating usapan (tungkol sa solar panel)." */
    data class Show(val about: String = "") : TalkIntent()
    /** "Ituloy natin ang usapan natin kahapon tungkol sa solar panel": that one is opened again. */
    data class Resume(val about: String = "", val span: LongRange? = null) : TalkIntent()
    /** "Burahin ang usapan natin." [ours]: it can only mean the one with Jarvis, not a chat in another app. */
    data class Delete(val all: Boolean = false, val ours: Boolean = true) : TalkIntent()

    companion object {
        private const val HEY = "^(?:(?:hey|ok|okay|sige|jarvis|please|paki|pakiusap|oy|uy|tara|halika|gusto ko(?:ng)?|let'?s|can you|could you)[, ]+)*"
        private const val SMALL = "(?: ?\\b(?:mo|nyo|ninyo|po|nga|na|ka|ulit|muna|naman|tayo|natin|nating|ating|aking|mong|ng|ang|yung|iyong|the|a|an|sa|me|us|to|again|now|ngayon|lahat|all|ako|akin|ko|kong|lang)\\b)*"
        private const val CHAT = "(?:chats?|usapan|conversations?|kwentuhan|kuwentuhan|session)"
        private const val TALK = "(?:pinag-?usapan|pinag-?uusapan|napag-?usapan|napag-?uusapan|usapan|chats?|conversations?|kwentuhan|kuwentuhan|discussion|talk)"
        /** A chat with someone else is none of ours. */
        private val THEIRS = Regex("(?i)\\b(?:kay|kina|messenger|viber|whatsapp|telegram|instagram|discord|sms|text|gc|group|chrome|browser|google|youtube|tiktok)\\b|\\bwith (?!jarvis|tuc|you)\\p{L}+|\\b(?:chat|usapan|conversation) (?:ni|nina|nila)\\b")

        private val NEW = Regex(HEY + "(?:(?:mag-?(?:umpisa|simula|start|open|bukas)|gumawa|gawa|simulan|umpisahan|start|begin|open|i-?open|buksan|create|make|bagong)$SMALL )?(?:(?:ng|ang|a|isang) )*(?:bagong|bago ng|new|fresh|panibagong) $CHAT$SMALL$", RegexOption.IGNORE_CASE)
        private val NEW_CARRY = listOf(
            Regex(HEY + "(?:.* )?(?:bagong|new|fresh|panibagong) $CHAT$SMALL,? (?:pero|but|at|and|tapos|na)$SMALL (?:ituloy|dalhin|dala|isama|itago|tandaan|keep|carry|continue|bring|kasama)\\b.*$", RegexOption.IGNORE_CASE),
            Regex(HEY + "(?:ituloy|ipagpatuloy|ilipat|dalhin|continue|move|carry)$SMALL .*\\b(?:sa|in|to|into) (?:a |an |isang )?(?:bagong|new|panibagong) $CHAT$SMALL$", RegexOption.IGNORE_CASE),
        )
        private const val OLD = "(?:dati|dating|luma|lumang|nakaraan|nakaraang|noon|ibang?|iba pang|past|old|older|previous|earlier|other|recent|saved)"
        private val SHOW = Regex(
            HEY + "(?:(?:ipakita|pakita|ilabas|patingin|tingnan|buksan|show|open|see|list|bring up|nasaan|nasan|where (?:is|are)|hanapin|find)$SMALL )?" +
                "(?:(?:mga |my |our |your )*(?:chat|usapan|conversation) history|(?:chat )?history (?:natin|ng (?:mga )?(?:chat|usapan)(?: natin)?)|history of (?:our )?(?:chats?|conversations?)|mga (?:usapan|pinag-?usapan|chat)(?: na)? natin|" +
                "(?:mga |my |our )*$OLD$SMALL (?:mga )?$CHAT|(?:my|our) $CHAT)" +
                "$SMALL(?: with (?:jarvis|you))?(?: (?:tungkol sa|tungkol kay|about|on|sa) (.+))?$", RegexOption.IGNORE_CASE,
        )
        private val RESUME = Regex(HEY + "(?:ituloy|itutuloy|ipagpatuloy|balikan|babalikan|bumalik(?: tayo)? sa|balik(?: tayo)? sa|continue|resume|go back to|get back to|pick up|reopen|buksan(?: ulit)?|open)$SMALL (.*)$", RegexOption.IGNORE_CASE)
        private val RESUMED = Regex("^(.*?)\\b$TALK\\b(.*)$", RegexOption.IGNORE_CASE)
        private val WHICH = Regex("(?:tungkol|about|patungkol|hinggil|regarding)(?: (?:sa|kay|kina|the|our|ang|mga|on))* (.+)$", RegexOption.IGNORE_CASE)
        private val LATEST = Regex("(?i)\\b(?:dati|dating|huli|huling|nakaraan|nakaraang|last|previous|earlier|old)\\b")
        private val DELETE = Regex(HEY + "(?:burahin|bura|i-?delete|delete|alisin|tanggalin|erase|clear|i-?clear|linisin|remove)$SMALL (.+)$", RegexOption.IGNORE_CASE)
        private val DELETED = Regex(
            "^(?:(?:mga|lahat|all|of|my|our|your|the|this|these|buong|itong|whole|entire|ng|na|$OLD)\\b ?)*(?:$TALK|(?:chat |usapan |conversation )?history)(?: (?:natin|na ito|ito|na 'to|history|ng (?:mga )?(?:usapan|chat)|with you|dito|here|na|po|lahat|ko))*$", RegexOption.IGNORE_CASE,
        )

        fun parse(said: String, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): TalkIntent? {
            val t = said.replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?').trim()
            if (t.isEmpty() || t.length > 160) return null
            if (NEW_CARRY.any { it.matches(t) }) return New(carry = true)
            if (THEIRS.containsMatchIn(t.replace(WHICH, ""))) return null
            if (NEW.matches(t)) return New()
            SHOW.find(t)?.let { m ->
                val about = m.groupValues[1].trim()
                if (When.of(about, now, zone) == null) return Show(about)
            }
            DELETE.find(t)?.groupValues?.get(1)?.let { what ->
                if (DELETED.matches(what)) return Delete(
                    all = Regex("(?i)\\b(?:lahat|all|mga|history|chats|conversations)\\b").containsMatchIn(t),
                    ours = Regex("(?i)\\b(?:natin|our|usapan|with you)\\b").containsMatchIn(what),
                )
            }
            RESUME.find(t)?.groupValues?.get(1)?.let { rest ->
                val m = RESUMED.find(rest) ?: return@let
                val span = When.of(rest, now, zone)
                val about = When.without(WHICH.find(m.groupValues[2])?.groupValues?.get(1).orEmpty())
                // "Ituloy natin ang usapan" alone is this very one: there is nothing to look for.
                if (span != null || about.isNotBlank() || LATEST.containsMatchIn(rest)) return Resume(about.trim(), span)
            }
            return null
        }

        private val BACK = Regex(
            "(?i)\\b(?:pinag-?usapan|napag-?usapan|napag-?uusapan|usapan natin|kwentuhan natin|nabanggit (?:ko|mo)|sinabi (?:ko|mo)|sinabing? (?:ko|mo)|itinanong ko|tinanong ko|naitanong ko|inutos ko|" +
                "(?:did|have|had) (?:i|we|you) (?:say|said|tell|told|ask|asked|talk|talked|discuss|discussed|mention|mentioned)|we (?:talked|discussed|spoke|were talking)|you (?:told|said|mentioned)|i (?:told|asked) you|our (?:last |previous |earlier )?(?:chat|conversation|talk))\\b",
        )
        /** They ask what was said between them ("ano ang pinag-usapan natin kahapon?"): that stands in no website, and is no order. */
        fun asksBack(said: String): Boolean = BACK.containsMatchIn(said) && !THEIRS.containsMatchIn(said.replace(WHICH, ""))
    }
}

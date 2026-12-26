package com.tuc6.core.agent

import com.tuc6.core.web.LookUp

/**
 * They do not want it done, nor only shown a button: they want to learn how. [goal]: what, in their
 * own words, "" for whatever is in front of them. [here]: led through it on the screen they are at.
 */
data class Teach(val goal: String, val here: Boolean) {
    /** What is said while TUC leads someone through something. */
    enum class Word { NEXT, AGAIN, LOOK, PAUSE, GO_ON, TAKE_OVER }

    companion object {
        /** "Turuan mo ako", "teach me how to": no doubt about it. */
        private val ASKED = Regex("^(?:turuan mo (?:ako|ko|kami)|turuan ako|paturo|pa-?turo|teach me|show me how|ituro mo (?:sa akin |sakin |samin )?(?:kung )?paano|ituro (?:sa akin |sakin )?(?:kung )?paano|ipakita mo (?:sa akin |sakin )?(?:kung )?paano|give me (?:the )?steps|(?:ano|anu|anong|anung)(?: ba)?(?: ang)?(?: mga)? (?:hakbang|steps?|proseso|paraan)|what are the steps)\\b")
        /** "Paano mag-…", "how do I …": about how, but maybe only a question to be answered. */
        private val HOW = Regex("^(?:paano|pano|papaano|paanong|panong|how|(?:ano|anu)(?: ba)?(?: ang)? (?:kailangan(?: kong)?|dapat(?: kong)?) (?:gawin )?(?:para|upang)|(?:ano|anong|anu)(?: ba)?(?: ang)?(?: mga)?(?: dapat)?(?: kong)? gagawin(?: ko)? (?:para|upang)|what (?:do|should|must) i do to)\\b")
        /** It is about something on the internet or in an app. */
        private val DIGITAL = Regex(
            "\\b(?:website|web ?page|site|online|internet|apps?|application|accounts?|akawnt|password|e-?mail|gmail|google|facebook|fb|messenger|instagram|tiktok|youtube|channel|shopee|lazada|gcash|maya|paypal|canva|capcut|github|chatgpt|gemini|zoom|netflix|spotify|" +
                "telegram|viber|whatsapp|twitter|reddit|linkedin|wattpad|roblox|steam|sss|philhealth|pag-?ibig|bir|nbi|psa|dfa|philsys|egov|lto|" +
                "log-?in|log in|mag-?log|sign-?in|sign in|sign-?up|sign up|mag-?sign|register|mag-?register|rehistro|mag-?parehistro|download|i-?download|mag-?download|upload|i-?upload|mag-?upload|install|i-?install|mag-?install|update|i-?update|subscribe|unsubscribe|post|mag-?post|i-?post|" +
                "browser|chrome|link|url|qr|captcha|otp|settings|cloud|drive|docs|sheets|form|wifi|wi-fi|hotspot|bluetooth|screenshot|wallpaper|ringtone|backup|i-?backup)\\b|\\b[a-z0-9-]+\\.(?:com|org|net|ph|io|gov|edu|app|ai|co|me)\\b",
        )
        private const val THIS = "(?:ito|dito|rito|ngayon|itong \\S+|this|here|now|this (?:page|screen|site|website|app|form)|sa (?:screen|page|website|site|app|form)(?: na)?(?: ito| nito)?)"
        /** About the screen in front: what to do on it, and what next. */
        private val HERE = Regex(
            "^(?:(?:ano|anong|anu|anung|ano na|ano na ang|what)(?: na| ba| naman| nga)*(?: ang| yung)?(?: mga)?(?: susunod| dapat| kailangan)?(?: na| kong| ko)*(?: gagawin| gawin| pipindutin| pindutin| hakbang| do i do| should i do| do i tap| should i tap| to do| do i press)(?: ko| natin| ba| na| next| rito)*(?: $THIS)?" +
                "|(?:ano|anong)(?: na)?(?: ang)? susunod(?: na(?: hakbang)?)?(?: $THIS)?|what(?:'s| is) next|what next|now what|what now|tapos ano(?: na)?" +
                "|(?:paano|pano)(?: ko| po| ba| ba ito)*(?: gamitin| gagamitin| to| gawin| gagawin| sagutan| punan| fill up| i-?fill up)?(?: ko)? $THIS(?: gamitin| gagawin| punan)?|how (?:do i|to|does)(?: use| do| fill (?:in|out|up)| work)? (?:this|here)(?: \\S+)?(?: work)?" +
                "|(?:gabayan|samahan|alalayan|tulungan|turuan) (?:mo )?(?:ako|ko|kami)(?: $THIS)?|(?:guide|help|teach|walk) me(?: through)?(?: $THIS)?)$",
        )
        /** "Gabayan mo ako sa …": led through that, on the screen. */
        private val LEAD = Regex("^(?:gabayan|samahan|alalayan) (?:mo )?(?:ako|ko|kami)(?:ng)? (?:sa |sa pag |kung paano |paano |na )?(.+)$|^(?:guide me|walk me)(?: through| to| in| on| with)*(?: how to)? (.+)$")
        private val EDGE = Regex("^(?:(?:kung|paano|pano|papaano|how|to|do|can|should|i|we|you|ako|ko|ba|po|nga|naman|kaya|natin|ang|ng|para|upang|sa|na|me|mo)\\s+)+")
        private val PLACE = Regex("^(?:pumunta|makapunta|makarating|papunta|magpunta)\\b")

        /** Not on a screen: something done by hand, or anywhere in the world. */
        fun real(goal: String) = !DIGITAL.containsMatchIn(goal.lowercase())

        /** "Paano magluto ng adobo", "how to tie a tie": something to be learned, by its verb. */
        private val DOING = Regex("^(?:mag(?!ing\\b|kano|aling|andang|ulang)|gumawa|gawin|gumamit|mang|mam(?!aya)|kumuha|pagkuha|i-|ayusin|linisin|lutuin|itali|itanim|buuin|sumayaw|lumangoy|tumugtog)")

        fun of(said: String): Teach? {
            val raw = LookUp.bare(said).trim().replace(Regex("\\s+"), " ")
            val t = tidy(raw)
            if (t.isEmpty() || t.split(' ').size > 40) return null
            if (HERE.matches(t)) return Teach("", here = true)
            LEAD.find(t)?.let { m -> return Teach(m.groupValues.drop(1).first { it.isNotBlank() }.trim(), here = true) }
            val asked = ASKED.find(t)
            val how = if (asked == null) HOW.find(t) else null
            val m = asked ?: how ?: return null
            val goal = EDGE.replace(t.substring(m.range.last + 1).trim() + " ", "").trim()
            if (goal.isEmpty()) return if (asked != null) Teach("", here = true) else null
            if (Regex("^$THIS$").matches(goal)) return Teach("", here = true)
            // "How far is the moon", "paano kung umulan": a question like any other, unless they asked to be taught.
            val learn = DIGITAL.containsMatchIn(goal) || DOING.containsMatchIn(goal) || t.startsWith("how to ")
            if (how != null && (!learn || PLACE.containsMatchIn(goal) || Regex("^(?:much|many|old|far|long|big|tall|is|are|was|did|does|come|about)\\b").containsMatchIn(goal))) return null
            return Teach(goal, here = false)
        }

        private val NEXT = setOf("next", "susunod", "sunod", "tapos", "tapos na", "tapos ko na", "tapos na ako", "nagawa ko na", "nagawa na", "nandito na ako", "andito na ako", "done", "i'm done", "im done", "ok na", "okay na", "meron na", "i did it", "skip", "laktaw", "laktawan", "next step", "susunod na", "ano na", "nakapasok na ako", "napindot ko na", "na-type ko na", "nalagay ko na")
        private val AGAIN = setOf("again", "ulit", "ulitin", "ulitin mo", "repeat", "say that again", "isa pa", "ano ulit", "ano ulit yun")
        private val LOOK = Regex("^(?:(?:hindi|di|wala)(?: ko)?(?: naman)?(?: makita| mahanap| nakikita| nahahanap)(?: .{0,30})?|wala(?: dito| naman| diyan| akong makita| po dito)?|nasaan(?: na)?(?: yan| iyan| yun)?|saan(?: dyan| diyan| yan| iyan| yun| ba)*|where(?: is it| is that)?|look again|tingnan mo ulit|i (?:can't|cant|cannot|don't) (?:see|find)(?: it| that)?|hindi (?:yan|iyan|yun|ito)|mali(?: yan| ka| yata)?|iba (?:ang|na ang|yung) (?:nakalagay|nakikita ko|lumabas)|ayaw(?: gumana| pumunta)?|hindi gumagana)$")
        private val TAKE_OVER = Regex("^(?:ikaw na(?: lang)?(?: gumawa| ang gumawa| bahala| mag\\S*)?|gawin mo na(?: lang)?|ikaw na lang gumawa|do it for me|you do it|do it yourself|ikaw ang gumawa)$")

        /** While someone is led: "tapos na", "hindi ko makita", "ikaw na lang"; null for anything else. */
        fun word(said: String): Word? {
            val t = tidy(said)
            return when {
                t in NEXT -> Word.NEXT
                t in AGAIN -> Word.AGAIN
                t in setOf("pause", "sandali", "saglit", "teka", "wait", "hintay", "i-pause", "teka muna") -> Word.PAUSE
                t in setOf("continue", "go on", "resume", "ituloy", "tuloy", "sige", "sige tuloy", "magpatuloy", "tuloy na") -> Word.GO_ON
                TAKE_OVER.matches(t) -> Word.TAKE_OVER
                LOOK.matches(t) -> Word.LOOK
                else -> null
            }
        }

        private fun tidy(s: String): String {
            var t = " " + s.lowercase().trim().replace('’', '\'').replace(Regex("[?!,;:]+|\\.+(?=\\s|$)"), " ").replace(Regex("\\s+"), " ").trim() + " "
            t = t.replace(Regex("^ (?:(?:hey|ok|okay|jarvis|please|pls) )+"), " ").replace(" paki turuan ", " turuan ").replace(" pakituruan ", " turuan ").replace(" pakituro ", " ituro mo ")
            for (w in listOf("po", "please", "pls", "nga", "naman", "lang", "muna", "sana", "ba", "kaya")) repeat(2) { t = t.replace(" $w ", " ") }
            return t.trim()
        }
    }
}

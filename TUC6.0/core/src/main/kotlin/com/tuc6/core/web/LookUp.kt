package com.tuc6.core.web

import com.tuc6.core.snap.TextMatch

/** Something to be found out on the internet. An empty [query] with [news]: today's headlines. */
data class LookUp(val query: String, val news: Boolean = false) {
    companion object {
        private val RESEARCH = Regex("\\b(?:(?:mag|i|pag)?[- ]?(?:re|ri)?sear?ch(?:in|an)?|(?:mag|i)?[- ]?(?:re|ri)serts?|(?:mag)?saliksik(?:in)?|look ?up|find out)\\b")
        /** Of the words above only these mean "find out for me"; plain "search" is an order for the app in front. */
        private val FOR_ME = Regex("\\b(?:(?:mag|i|pag)?[- ]?(?:re|ri)sear?ch(?:in|an)?|(?:mag|i)?[- ]?(?:re|ri)serts?|(?:mag)?saliksik(?:in)?|look ?up|find out)\\b")
        private val NEWS = Regex("\\b(?:balita|balitang|balitaan|news|headline|headlines)\\b")
        private val WANTS_NEWS = Regex("\\b(?:ano|anong|anu|may|meron|mga|hanap|hanapin|hanapan|maghanap|bigyan|sabihin|sabihan|balitaan|latest|pinakabago|pinakabagong|bagong|ngayon|today|what|whats|tell|give|get|find|show|search|kumusta|kamusta)\\b")
        /** Orders for an app, a place on the screen or a message, not questions to the internet. */
        private val OTHER = Regex("\\b(?:buksan|open|isara|close|ituro|pakituro|nasaan|saan|where|basahin|read|type|itype|tap|click|pindutin|share|ishare|post|ipost|send|ipadala|text|message|scroll|download|install|youtube|facebook|tiktok|messenger|app|notification|notifications|note|notes)\\b")
        private val FILLER = Regex(
            "\\b(?:jarvis|please|paki|pakiusap|nga|naman|po|ka|mo|ako|ko|akin|para|sakin|natin|tayo|me|us|for|lang|muna|daw|kung|ano|anong|anu|may|meron|hanap|hanapin|hanapan|maghanap|bigyan|sabihin|sabihan|give|tell|get|find|show|search|" +
                "sa google|google|sa internet|internet|sa web|online|on the web|on the internet|what|whats|is|are|the|mga|about|tungkol|regarding|hinggil|ngayon|ngayong araw|today|latest|pinakabago|pinakabagong|bagong|kumusta|kamusta)\\b",
        )
        private val EDGE = Regex("^(?:(?:ang|ng|sa|na|at|in|on|of|and|ba|yung|iyong|a|an)\\b\\s*)+|(?:\\s*\\b(?:ang|ng|sa|na|at|in|on|of|and|ba|yung|for|to))+$")

        /** Plainly asked for ("mag-research ka ng…", "ano ang balita?"), or null. Anything less plain is for the AI to tell. */
        fun of(said: String): LookUp? {
            val t = said.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s'&+.-]"), " ").replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty() || t.split(' ').size > 30) return null
            val news = NEWS.containsMatchIn(t)
            val research = FOR_ME.containsMatchIn(t)
            if (!research && !(news && WANTS_NEWS.containsMatchIn(t))) return null
            if (OTHER.containsMatchIn(t)) return null
            var q = (if (research) RESEARCH.replace(t, " ") else t).replace(NEWS, " ")
            q = FILLER.replace(q, " ").replace(Regex("(?<=\\s|^)(?:mag|i|pag)?-(?=\\s|$)"), " ").replace(Regex("\\b(?:mag|pag)\\b"), " ").replace(Regex("\\s+"), " ").trim(' ', '-', '.')
            repeat(2) { q = EDGE.replace(q, "").trim(' ', '-', '.') }
            if (q.isEmpty() && !news) return null
            // As they wrote it: "AI", not "ai".
            return LookUp(q.split(' ').joinToString(" ") { w -> Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(w) + "(?![\\p{L}\\p{N}])").find(said)?.value ?: w }, news)
        }

        internal fun same(a: String, b: String) = TextMatch.normalize(a) == TextMatch.normalize(b)
    }
}

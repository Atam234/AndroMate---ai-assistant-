package com.tuc6.core.agent

/**
 * Orders TUC does at once, with no AI call: the direct commands of AndroMate's action runner
 * (flashlight, volume, media keys, battery, alarms, calls and messages by contact name, open an
 * app, search YouTube) as typed, checked actions. One of these takes a fraction of a second; the
 * agent needs a screenshot and a model reply per step.
 *
 * Only a plain, single order matches. A question about how or where ("paano i-on ang Wi-Fi?")
 * stays a question (TUC points), and anything with a second part ("buksan ang Settings at ituro
 * ang Wi-Fi") goes to the agent.
 */
sealed class QuickCommand {
    data class Torch(val on: Boolean) : QuickCommand()
    data class Volume(val change: Change, val percent: Int = 0) : QuickCommand()
    data class Media(val key: MediaKey) : QuickCommand()
    data class Brightness(val change: Change, val percent: Int = 0) : QuickCommand()
    data class Switch(val toggle: Toggle, val on: Boolean) : QuickCommand()
    data class Global(val action: GlobalAction) : QuickCommand()
    data class OpenApp(val name: String) : QuickCommand()
    data object Battery : QuickCommand()
    data object Time : QuickCommand()
    data object Date : QuickCommand()
    data class Alarm(val hour: Int, val minute: Int, val label: String = "") : QuickCommand()
    data class Timer(val seconds: Int) : QuickCommand()
    /** Calls the contact (confirmed first). */
    data class Call(val who: String) : QuickCommand()
    /** Opens the messaging app with the text written; the user presses send. */
    data class Text(val who: String, val body: String) : QuickCommand()
    /** Opens the WhatsApp chat with the text written; the user presses send. */
    data class WhatsApp(val who: String, val body: String) : QuickCommand()
    data class YouTube(val query: String) : QuickCommand()
    data class WebSearch(val query: String) : QuickCommand()
    /** A website by its address ("github.com"). */
    data class OpenSite(val url: String) : QuickCommand()
    data class Navigate(val place: String) : QuickCommand()
    data object Photo : QuickCommand()
    /** Closes an app for real (Shizuku or root: force stop). */
    data class ForceStop(val app: String) : QuickCommand()
    /** Ends every app in the background (Shizuku or root). */
    data object CloseAll : QuickCommand()
    /** Frees the cache space of every app (Shizuku or root). */
    data object ClearCache : QuickCommand()
    /** Restarts ([restart]) or turns off the phone; always confirmed first. */
    data class Power(val restart: Boolean) : QuickCommand()
    /** Reads the notifications aloud, or clears them ([clear]). */
    data class Notifications(val clear: Boolean) : QuickCommand()
    /** One of TUC's own parts: its Live talk, its camera, its settings, its chat, its bubble. Only Live and the bubble can be turned off. */
    data class Mine(val part: Own, val on: Boolean = true) : QuickCommand()
    /** Moves the page; UP shows what is higher up. */
    data class Scroll(val motion: Motion) : QuickCommand()
    /** Ends whatever TUC is doing. */
    data object Stop : QuickCommand()

    enum class Change { UP, DOWN, SET, MUTE, UNMUTE }
    enum class MediaKey { PLAY, PAUSE, NEXT, PREVIOUS }
    enum class GlobalAction { HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT, LOCK }

    companion object {
        /**
         * The order as a quick command, or null when it needs the agent (or is a question to point at).
         * [last]: the scroll going on or just done, for "pa", "konti pa", "pataas naman".
         */
        fun parse(said: String, last: Motion? = null): QuickCommand? {
            // Messages first, on the words as said (case and "po" kept): their text may hold anything.
            message(said.trim().replace(Regex("\\s+"), " "))?.let { return it }
            val t = clean(said)
            if (t.isEmpty()) return null
            // TUC's own parts first: "stop live" ends Live, "buksan ang live" is no app.
            Own.parse(t)?.let { return it }
            if (Halt.parse(said) == Halt()) return Stop
            info(t)?.let { return it }
            navigate(t)?.let { return it }
            if (!isQuestion(t)) Motion.parse(said, last)?.let { return Scroll(it) }
            if (isQuestion(t) || hasSecondPart(t)) return null
            return torch(t) ?: volume(t) ?: media(t) ?: brightness(t) ?: switch(t) ?: power(t) ?: system(t) ?: global(t) ?: alarm(t)
                ?: timer(t) ?: call(t) ?: youtube(t) ?: search(t) ?: photo(t) ?: forceStop(t) ?: openApp(t)
        }

        // ---- the words -------------------------------------------------------------------------

        /** Lower case, one space, no "po"/"please"/"naman", "paki-"/"i-" forms joined ("pakibuksan" → "buksan"). */
        fun clean(s: String): String {
            var t = " " + s.lowercase().replace(Regex("[!?.。]+$"), "").replace('’', '\'') + " "
            t = t.replace(Regex("\\s+"), " ")
            for (w in listOf("po", "please", "pls", "naman", "nga", "lang", "muna", "sana", "pakiusap", "hey", "ok", "okay"))
                t = t.replace(" $w ", " ").replace(" $w ", " ")
            // "pakibuksan" → "buksan", but "pakita" and "pakinggan" are words of their own.
            t = t.replace(Regex(" paki-"), " ").replace(Regex(" paki(?=(buksan|bukas|patayin|isara|tawagan|tawagin|lakasan|hinaan|liwanagan|dilimin|ituloy|i-|on |off |open|play|text|send|search|hanap|set))"), " ")
            t = t.replace(Regex(" i ([a-z])"), " i-$1").replace(Regex(" mag ([a-z])"), " mag-$1")
            // "lakasan mo ang volume", "tawagan mo si Mama": the "mo" after the verb says nothing.
            t = t.trim().replace(Regex("\\s+"), " ").replaceFirst(Regex("^(\\S+) (mo|ka|ninyo)( |$)"), "$1 ")
            return t.trim()
        }

        private val QUESTION = Regex("^(paano|pano|saan|nasaan|asan|nasan|ituro|ipakita|where|how|show me|bakit|why|ano ang|ano yung|what is|which)\\b")
        private fun isQuestion(t: String) = QUESTION.containsMatchIn(t)
        private val SECOND = Regex(" (at|tapos|pagkatapos|saka|and|then|and then) ")
        private fun hasSecondPart(t: String) = SECOND.containsMatchIn(" $t ")

        private val ON = Regex("^(i-on|ion|on|buksan|bukas|buhayin|sindihan|paganahin|turn on|switch on|enable|activate)\\b")
        private val OFF = Regex("^(i-off|ioff|off|patayin|isara|sara|turn off|switch off|disable|deactivate|alisin)\\b")
        /** Words after the verb that say nothing ("ang", "yung", "mo"). */
        private fun obj(t: String, verb: Regex): String? {
            val m = verb.find(t) ?: return null
            return t.substring(m.range.last + 1).trim().replace(Regex("^(mo|ko|ninyo)\\s+"), "")
                .replace(Regex("^(na|ang|yung|ung|the|my|ng)\\s+"), "").replace(Regex("^(na|ang|yung|ung|the|my|ng)\\s+"), "").trim()
        }

        // ---- each kind -------------------------------------------------------------------------

        private val TORCH = Regex("^(flashlight|flash light|torch|flash|ilaw ng (phone|cellphone|cp|selpon))$")
        private fun torch(t: String): QuickCommand? {
            obj(t, ON)?.let { if (TORCH.matches(it)) return Torch(true) }
            obj(t, OFF)?.let { if (TORCH.matches(it)) return Torch(false) }
            return null
        }

        private fun percent(t: String): Int? = Regex("(\\d{1,3}) ?(%|percent|porsyento|porsiyento)?$").find(t)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 100)

        private val SOUND = "(volume|tunog|sound|boses)"
        private fun volume(t: String): QuickCommand? = when {
            Regex("^(lakasan|palakasin|taasan|itaas|volume up|turn up|louder)( ang| the| yung)? ?$SOUND?$").matches(t) -> Volume(Change.UP)
            Regex("^(hinaan|pahinain|ibaba|babaan|volume down|turn down|quieter|lower)( ang| the| yung)? ?$SOUND?$").matches(t) &&
                (t.contains(Regex(SOUND)) || t.split(' ').size == 1) -> Volume(Change.DOWN)
            Regex("^(i-mute|imute|mute|patahimikin|silent|i-silent)( ang| the)? ?(phone|cellphone|$SOUND)?$").matches(t) -> Volume(Change.MUTE)
            Regex("^(i-unmute|unmute)( ang| the)? ?(phone|$SOUND)?$").matches(t) -> Volume(Change.UNMUTE)
            Regex("^(volume|lakas ng tunog)( sa| to| ng)? \\d{1,3} ?(%|percent|porsyento)?$").matches(t) -> Volume(Change.SET, percent(t) ?: 50)
            else -> null
        }

        private val MUSIC = "(music|musika|kanta|tugtog|song|video|ang tugtog|ang kanta|ang music)"
        private fun media(t: String): QuickCommand? = when {
            Regex("^(i-play|play|ituloy|resume|patugtugin|tugtugin)( ang| the| yung)? ?$MUSIC?$").matches(t) -> Media(MediaKey.PLAY)
            Regex("^(i-pause|pause|ihinto|hinto|itigil|stop)( ang| the| yung)? $MUSIC$|^(i-pause|pause)$").matches(t) -> Media(MediaKey.PAUSE)
            Regex("^(next|susunod|sunod|skip|laktawan)( na)? ?$MUSIC?$|^(next|skip) (song|track)$").matches(t) -> Media(MediaKey.NEXT)
            Regex("^(previous|nakaraang|nakaraan|bumalik sa nakaraang|balik)( na)? ?$MUSIC$|^previous( song| track)?$").matches(t) -> Media(MediaKey.PREVIOUS)
            else -> null
        }

        private val SCREEN = "(screen|liwanag|brightness|ilaw ng screen)"
        private fun brightness(t: String): QuickCommand? = when {
            Regex("^(liwanagan|paliwanagin|taasan ang brightness|brighter|brightness up)( ang| the)? ?$SCREEN?$").matches(t) -> Brightness(Change.UP)
            Regex("^(dilimin|padilimin|ibaba ang brightness|hinaan ang brightness|dimmer|darker|brightness down)( ang| the)? ?$SCREEN?$").matches(t) -> Brightness(Change.DOWN)
            Regex("^(brightness|liwanag)( sa| to| ng)? \\d{1,3} ?(%|percent|porsyento)?$").matches(t) -> Brightness(Change.SET, percent(t) ?: 50)
            else -> null
        }

        private fun toggleOf(o: String): Toggle? = when {
            Regex("^(wi-?fi|wifi|wireless)$").matches(o) -> Toggle.WIFI
            Regex("^(bluetooth|bt|blutut)$").matches(o) -> Toggle.BLUETOOTH
            Regex("^(mobile data|data|cellular data|load data)$").matches(o) -> Toggle.MOBILE_DATA
            Regex("^(airplane mode|airplane|flight mode|eroplano)$").matches(o) -> Toggle.AIRPLANE
            Regex("^(do not disturb|dnd|huwag istorbohin)$").matches(o) -> Toggle.DND
            Regex("^(auto-?rotate|rotation|auto rotate|ikot ng screen)$").matches(o) -> Toggle.ROTATION
            Regex("^(location|gps|lokasyon)$").matches(o) -> Toggle.LOCATION
            Regex("^(dark mode|dark theme|night mode|dark|madilim na tema)$").matches(o) -> Toggle.DARK_MODE
            Regex("^(battery saver|power saving( mode)?|power saver|low power mode|pang-tipid ng baterya|tipid baterya|battery saving( mode)?)$").matches(o) -> Toggle.BATTERY_SAVER
            Regex("^(nfc)$").matches(o) -> Toggle.NFC
            Regex("^(auto-?brightness|auto brightness|adaptive brightness)$").matches(o) -> Toggle.AUTO_BRIGHTNESS
            else -> null
        }
        private fun switch(t: String): QuickCommand? {
            obj(t, ON)?.let { o -> toggleOf(o)?.let { return Switch(it, true) } }
            obj(t, OFF)?.let { o -> toggleOf(o)?.let { return Switch(it, false) } }
            return null
        }

        private val PHONE = "(phone|cellphone|cp|selpon|telepono|device)"
        private fun power(t: String): QuickCommand? = when {
            Regex("^(i-restart|irestart|restart|i-reboot|ireboot|reboot)( mo)?( ang| the| my| yung)? ?$PHONE?$").matches(t) -> Power(true)
            Regex("^(patayin|i-shutdown|ishutdown|shutdown|shut down|power off|turn off|i-off|off)( mo)?( ang| the| my| yung)? $PHONE$|^(i-shutdown|shutdown|shut down|power off)$").matches(t) -> Power(false)
            else -> null
        }

        private fun system(t: String): QuickCommand? = when {
            Regex("^(isara|sara|close|i-close|patayin|kill|i-kill|force stop|i-force stop)( mo)?( ang)? (lahat ng|all|ang lahat ng|lahat ng mga|all the|all of the|mga) (apps?|application|applications|nakabukas na app|bukas na app)( na nakabukas| sa background| in the background)?$").matches(t) ||
                Regex("^(linisin|i-clear|clear|i-boost|boost|i-free|free up|palayain)( ang| the| yung)? (ram|memory|memorya)$").matches(t) -> CloseAll
            Regex("^(linisin|i-clear|clear|burahin|alisin|i-delete|delete)( ang| the| lahat ng| all| yung)? (mga )?(cache|caches|junk|basura)( files?)?( ng phone| ng mga app)?$").matches(t) -> ClearCache
            else -> null
        }

        private fun forceStop(t: String): QuickCommand? {
            val m = Regex("^(force stop|i-force stop|force-stop|force close|isara|sara|close|i-close|patayin|ihinto|kill|i-kill|quit|exit)( mo)?( ang| the| yung| ung)? (.+?)( app)?$").find(t) ?: return null
            val name = m.groupValues[4].trim()
            // "patayin ang ilaw sa sala": a place in the sentence means a thing in the house, not an app.
            if (name.isBlank() || name.split(' ').size > 3 || NOT_APPS.matches(name) || toggleOf(name) != null || TORCH.matches(name) || " $name ".contains(" sa ") ||
                Regex("^($PHONE|music|musika|kanta|tugtog|video|alarm|timer|ilaw|pinto|bintana|tv|aircon|electric fan|ito|iyan)$").matches(name)) return null
            return ForceStop(name)
        }

        private fun global(t: String): QuickCommand? = when {
            Regex("^(home|go home|bumalik sa home|sa home|home screen|pumunta sa home)$").matches(t) -> Global(GlobalAction.HOME)
            Regex("^(back|go back|bumalik|balik)$").matches(t) -> Global(GlobalAction.BACK)
            Regex("^(recents?|recent apps|buksan ang recent apps|ipakita ang mga app na bukas)$").matches(t) -> Global(GlobalAction.RECENTS)
            Regex("^((buksan|open|ibaba)( ang| the)? )?(notifications?|notipikasyon)$").matches(t) -> Global(GlobalAction.NOTIFICATIONS)
            Regex("^((buksan|open)( ang| the)? )?quick settings$").matches(t) -> Global(GlobalAction.QUICK_SETTINGS)
            Regex("^(i-screenshot|screenshot|kumuha ng screenshot|mag-screenshot|take a screenshot|screenshot mo)( ang screen| ito)?$").matches(t) -> Global(GlobalAction.SCREENSHOT)
            Regex("^(i-lock|lock|ilock)( ang| the)? ?(phone|cellphone|screen|cp)?$").matches(t) -> Global(GlobalAction.LOCK)
            else -> null
        }

        private val NOTIFS = "(mga )?(notifications?|notifs?|notipikasyon)"
        private fun info(t: String): QuickCommand? = when {
            Regex("^(basahin|read|i-read|check|tingnan|ano|anong|ano ang|ano yung|ipakita)( mo)?( ang| my| the| yung)? $NOTIFS( ko)?( ngayon)?$").matches(t) ||
                Regex("^(may|meron|merong|mayroon) ?(ba)? ?(bago|bagong|new)? ?(message|mensahe|text|notification|notif|chat)s?( ba)?( ako)?$").matches(t) ||
                Regex("^(any )?(new )?(messages|notifications)$").matches(t) -> Notifications(false)
            Regex("^(linisin|burahin|i-clear|clear|alisin|tanggalin|dismiss)( lahat ng| all| ang lahat ng| ang| the| yung| lahat)? $NOTIFS$").matches(t) -> Notifications(true)
            Regex("\\b(baterya|battery|batt|charge)\\b").containsMatchIn(t) &&
                Regex("^(ilan|ilang|gaano|ano|anong|how much|what|check|tingnan|battery|baterya|batt)").containsMatchIn(t) &&
                !Regex("\\b(saver|setting|settings|i-on|i-off|on|off)\\b").containsMatchIn(t) -> Battery
            Regex("^(anong oras|ano oras|what time is it|what time|oras na|time na|ilang oras na)( na| ngayon| na ngayon| now| is it)?$").matches(t) -> Time
            Regex("^(anong petsa|ano petsa|anong araw|ano araw|what day|what date|petsa|anong date)( na| ngayon| today| is it| is today| ba ngayon)?$").matches(t) -> Date
            else -> null
        }

        /** "7", "7:30", "7.30", with am/pm or "ng umaga/hapon/gabi"/"madaling araw" after it. */
        private val CLOCK = Regex("(\\d{1,2})(?:[:.](\\d{2}))? ?(am|a\\.m\\.|pm|p\\.m\\.|ng umaga|umaga|ng hapon|hapon|ng gabi|gabi|ng tanghali|madaling araw|ng madaling araw)?")
        private fun alarm(t: String): QuickCommand? {
            val m = Regex("^(alarm|mag-alarm|i-alarm|set alarm|set an alarm|gisingin ako|wake me up|i-set ang alarm|alarma)( for| sa| ng| at| ng alas| sa alas| alas)? ").find(t) ?: return null
            val c = CLOCK.find(t.substring(m.range.last + 1)) ?: return null
            var h = c.groupValues[1].toIntOrNull() ?: return null
            val min = c.groupValues[2].toIntOrNull() ?: 0
            val part = c.groupValues[3]
            if (h > 23 || min > 59) return null
            if (Regex("pm|p\\.m\\.|hapon|gabi").containsMatchIn(part) && h in 1..11) h += 12
            if (Regex("am|a\\.m\\.|umaga|madaling araw").containsMatchIn(part) && h == 12) h = 0
            if (part.contains("tanghali") && h in 1..4) h += 12
            return Alarm(h, min)
        }

        private fun timer(t: String): QuickCommand? {
            val m = Regex("^(timer|mag-timer|i-timer|set a timer|set timer|orasan mo)( for| ng| sa)? (\\d{1,3}) ?(segundo|seconds?|secs?|minuto|minutes?|mins?|oras|hours?)$").find(t) ?: return null
            val n = m.groupValues[3].toInt()
            val unit = m.groupValues[4]
            val sec = when {
                unit.startsWith("seg") || unit.startsWith("sec") -> n
                unit.startsWith("min") -> n * 60
                else -> n * 3600
            }
            return if (sec in 1..86_400) Timer(sec) else null
        }

        private fun call(t: String): QuickCommand? {
            val m = Regex("^(tawagan|tawagin|i-call|call|dial|tumawag kay|tumawag sa|phone)( mo)?( si| kay| sa| ang)? (.+)$").find(t) ?: return null
            val who = m.groupValues[4].trim()
            return if (who.isBlank() || who.split(' ').size > 4) null else Call(who)
        }

        /** "i-text si Mama: pauwi na ako", "text Ben na late ako", "i-whatsapp si Ana ng hello". The text keeps its case. */
        private fun message(said: String): QuickCommand? {
            val ic = setOf(RegexOption.IGNORE_CASE)
            val m = Regex("^(?:jarvis,? )?(?:paki-?)?(i-text|itext|text|mag-text|i-message|imessage|message|i-sms|sms|i-whatsapp|iwhatsapp|whatsapp|mag-whatsapp)( po)?( mo)?( po)?( kay| si| sa| ang)? (.+)$", ic).find(said) ?: return null
            val rest = m.groupValues[6]
            val wa = m.groupValues[1].lowercase().contains("whatsapp")
            val split = Regex("^([^:]+?)\\s*:\\s*(.+)$").find(rest)
                ?: Regex("^(\\S+(?: \\S+)?)\\s+(?:na|ng|that|saying|sabihin mo na|sabihin na|sabihing)\\s+(.+)$", ic).find(rest)
                ?: return null
            val who = split.groupValues[1].trim().replace(Regex("^(si|kay) ", RegexOption.IGNORE_CASE), "").trim().lowercase()
            val body = split.groupValues[2].trim()
            if (who.isBlank() || body.isBlank() || who.split(' ').size > 4) return null
            return if (wa) WhatsApp(who, body) else Text(who, body)
        }

        private fun youtube(t: String): QuickCommand? {
            Regex("^(i-play|play|patugtugin|tugtugin|hanapin|search|panoorin|watch|i-search|manood ng)( ang| yung| the)? (.+?) (sa|on|in) (youtube|yt)$").find(t)?.let { return YouTube(it.groupValues[3].trim()) }
            Regex("^(youtube|yt)( search)? (.+)$").find(t)?.let { return YouTube(it.groupValues[3].trim()) }
            return null
        }

        private fun search(t: String): QuickCommand? {
            Regex("^(i-google|igoogle|google|i-search|isearch|search for|search|hanapin|look up)( ang| sa google ang| sa google| sa internet ang| yung| for)? (.+?)( sa google| on google| sa internet| online)?$").find(t)?.let {
                val q = it.groupValues[3].trim()
                // "hanapin ang Wi-Fi" is about the screen: only a search when it says where to search.
                val verb = it.groupValues[1]
                val web = verb.contains("google") || verb.contains("search") || verb == "look up" ||
                    it.groupValues[2].contains(Regex("google|internet")) || it.groupValues[4].isNotBlank()
                if (web && q.isNotBlank()) return WebSearch(q)
            }
            return null
        }

        private fun navigate(t: String): QuickCommand? {
            val m = Regex("^(ituro|ipakita|ituro mo|ipakita mo)?\\s*(ang )?(daan|direksyon|directions?)( papunta| papuntang| patungo)?( sa| to)? (.+)$").find(t)
                ?: Regex("^(navigate|navigation|dalhin ako|i-navigate|paano pumunta|paano makarating|directions)( sa| to| papunta sa)? (.+)$").find(t)
                ?: return null
            val place = m.groupValues.last().trim()
            return if (place.isBlank() || place in setOf("home screen", "settings")) null else Navigate(place)
        }

        private fun photo(t: String): QuickCommand? =
            if (Regex("^(kumuha ng|kunan ng|take a|mag-picture|mag-selfie|picturan)( litrato| larawan| picture| photo| selfie| pic)?( mo)?( ako| ito)?$").matches(t) &&
                !t.contains("screenshot")) Photo else null

        private val NOT_APPS = Regex("^(ang )?(screen|phone|cellphone|pinto|ilaw|volume|tunog|ito|iyan|yan|yun|link|file|message|mensahe|notification.*|chat|daan|camera ng .+)$")
        private fun openApp(t: String): QuickCommand? {
            val o = obj(t, Regex("^(buksan|bukas|open|i-open|iopen|launch|simulan|start|pumunta sa|go to|punta sa)\\b")) ?: return null
            val name = o.removeSuffix(" app").removePrefix("app ").trim()
            com.tuc6.core.web.Address.said(name.replace(Regex("^(?:website|site|page|link)(?: ng| of)? |^(?:sa|to) "), ""))?.let { return OpenSite(it) }
            if (name.isBlank() || name.split(' ').size > 4 || NOT_APPS.matches(name) || toggleOf(name) != null || TORCH.matches(name)) return null
            return OpenApp(name)
        }
    }
}

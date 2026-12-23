package com.tuc6.core.agent

import com.tuc6.core.hear.Sound
import com.tuc6.core.snap.TextMatch

/**
 * TUC's own parts, called by name like an app: "buksan ang live", "mag-live tayo", "camera ni Jarvis".
 * They come before any app, so that "live" is never taken for something else that is installed.
 */
enum class Own(val title: String) {
    LIVE("Live"), CAMERA("TUC camera"), SETTINGS("TUC settings"), CHAT("TUC chat");

    companion object {
        private const val ON = "buksan|bukas|open|i-open|start|i-start|simulan|umpisahan|launch|i-on|on|turn on|switch on|buhayin|paganahin|enable|activate|gamitin|use|punta sa|pumunta sa|go to|mag|go|balik sa|bumalik sa"
        private const val OFF = "patayin|isara|sara|close|i-close|off|i-off|turn off|switch off|stop|i-stop|itigil|tigil|tumigil sa|ihinto|hinto|tapusin|end|i-end|exit|quit|lumabas sa|disable|deactivate"
        private const val THE = "(?:(?:na|ang|yung|ung|the|mo|your|natin|tayo ng) )*"
        /** Spellings of "live" that are no other word. */
        private const val LIVE_WORD = "(?:live|layb|laib|laiv|layv|laive|lyve)"
        private const val LIVE_NAME = "(?:(?:tuc|jarvis|gemini)(?:'s)? )?$LIVE_WORD(?: (?:mode|voice|talk|na|tayo|ka|mo|ni jarvis|ni tuc|ng tuc|ng jarvis|sa tuc|agad|ngayon|now))*"
        private val LIVE_ON = Regex("^(?:(?:$ON) )?$THE$LIVE_NAME$|^mag-?$LIVE_NAME$")
        private val LIVE_OFF = Regex("^(?:$OFF) $THE$LIVE_NAME$")
        private fun mine(what: String) = Regex("^(?:(?:$ON) )?$THE(?:(?:tuc|jarvis)(?:'s)? $what|$what (?:mo|mode|ni jarvis|ni tuc|ng tuc|ng jarvis|sa tuc))$")
        private val PARTS = listOf(CAMERA to mine("(?:camera|kamera)"), SETTINGS to mine("settings?"), CHAT to mine("chat"))

        /** [t]: cleaned words ([QuickCommand.clean]). */
        fun parse(t: String): QuickCommand.Mine? = when {
            LIVE_OFF.matches(t) -> QuickCommand.Mine(LIVE, on = false)
            LIVE_ON.matches(t) -> QuickCommand.Mine(LIVE)
            else -> PARTS.firstOrNull { it.second.matches(t) }?.let { QuickCommand.Mine(it.first) }
        }

        /** The part that [title] names, exactly. */
        fun of(title: String): Own? = entries.firstOrNull { it.title.equals(title.trim(), ignoreCase = true) }

        /** How "live" comes out when it is heard badly. Some are words themselves, so they count only where a name is expected and no app has it. */
        private val LIVE_HEARD = setOf(
            "layb", "laib", "laiv", "layv", "laive", "laibe", "lyve", "lyv", "lyb", "life", "lifes", "layf", "laif", "lives", "liv", "lib", "libe", "leib", "leiv", "leave", "alive", "lay b", "la ive",
            "live na", "the live", "layp", "laip", "lipe", "laip mode", "life mode", "layb mode", "laiv mode",
        )
        /** Said this way, [title] is meant. */
        fun heardAs(name: String): Own? = LIVE.takeIf { TextMatch.normalize(name) in LIVE_HEARD }

        /** Like [Sound.likeness], for a name that may be one of these parts: "Live" is written one way and said another. */
        fun likeness(heard: String, title: String, how: Sound.How): Float =
            if (title == LIVE.title) maxOf(Sound.likeness(heard, title, how), Sound.likeness(heard, "layb", how)) else Sound.likeness(heard, title, how)
    }
}

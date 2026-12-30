package com.tuc6.app

import android.content.Context
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind

/**
 * Where the brain lives. Keys stay in app-private storage on the phone and go only to the
 * provider they belong to.
 */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("tuc6", Context.MODE_PRIVATE)

    var brain: ProviderConfig
        get() = read("brain") ?: ProviderConfig.PRESETS.getValue("Gemini (Google)")
        set(v) = write("brain", v)

    /** The Google account Gemini was set up with ("" = not signed in with Google). */
    var googleAccount: String
        get() = p.getString("google.account", "")!!
        set(v) = p.edit().putString("google.account", v).apply()

    /** Flash (fast) or Pro (smartest) when TUC picks the Gemini model itself. */
    var geminiTier: GeminiModels.Tier
        get() = runCatching { GeminiModels.Tier.valueOf(p.getString("gemini.tier", "FAST")!!) }.getOrDefault(GeminiModels.Tier.FAST)
        set(v) = p.edit().putString("gemini.tier", v.name).apply()

    /** TUC picks the newest Gemini itself (false once the model was typed in by hand). */
    var geminiAuto: Boolean
        get() = p.getBoolean("gemini.auto", true)
        set(v) = p.edit().putBoolean("gemini.auto", v).apply()

    /** When the model list was last read (Google retires models; TUC moves on by itself). */
    var geminiCheckedAt: Long
        get() = p.getLong("gemini.checked", 0L)
        set(v) = p.edit().putLong("gemini.checked", v).apply()

    /** The models the key can use, so another one answers when one is used up. Empty until read. */
    var geminiModels: List<String>
        get() = p.getString("gemini.models", "")!!.split(',').filter { it.isNotBlank() }
        set(v) = p.edit().putString("gemini.models", v.joinToString(",")).apply()

    /** The key's models that work live (talking, and writing down speech as it is spoken). Empty until read. */
    var geminiLiveModels: List<String>
        get() = p.getString("gemini.live", "")!!.split(',').filter { it.isNotBlank() }
        set(v) = p.edit().putString("gemini.live", v.joinToString(",")).apply()

    /** When "Sign in with Google" sent the user to AI Studio (0 = not waiting for a key). */
    var googleSignInAt: Long
        get() = p.getLong("google.signInAt", 0L)
        set(v) = p.edit().putLong("google.signInAt", v).commit().let { }

    /** A key TUC read off AI Studio's screen itself, waiting for the app to take it. */
    var googleCaughtKey: String
        get() = p.getString("google.caught", "")!!
        set(v) = p.edit().putString("google.caught", v).commit().let { }

    /** The screen that started the sign-in, brought back when the key is in hand. */
    var googleFrom: String
        get() = p.getString("google.from", "")!!
        set(v) = p.edit().putString("google.from", v).apply()

    /** Gemini is the brain and has a key. */
    /** There is a model to ask. */
    val brainReady: Boolean get() = brain.apiKey.isNotBlank()
    val geminiReady: Boolean get() = brain.let { it.kind == ProviderKind.GEMINI && it.apiKey.isNotBlank() }

    /** The key for Gemini Live: its own, or the brain's when the brain is Gemini. */
    val liveKeyOrBrain: String
        get() = geminiLiveKey.ifBlank { brain.takeIf { it.kind == ProviderKind.GEMINI }?.apiKey.orEmpty() }

    /** Optional UGround-style grounding model; null means the brain grounds its own [FIND:...] marks. */
    var grounder: ProviderConfig?
        get() = if (p.getBoolean("grounder.on", false)) read("grounder") else null
        set(v) { p.edit().putBoolean("grounder.on", v != null).apply(); if (v != null) write("grounder", v) }

    var geminiLiveKey: String
        get() = p.getString("live.key", "") ?: ""
        set(v) = p.edit().putString("live.key", v).apply()

    /** Gemini Live model id; Google renames these often, so it is editable. */
    var geminiLiveModel: String
        get() = p.getString("live.model", DEFAULT_LIVE_MODEL) ?: DEFAULT_LIVE_MODEL
        set(v) = p.edit().putString("live.model", v).apply()

    var language: String
        get() = p.getString("language.answer", null)?.takeIf { it.isNotBlank() } ?: AUTO
        set(v) = p.edit().putString("language.answer", v.trim()).apply()
    /** Answers come in the language you speak. (Before 7.4 every phone had "English" here, chosen or not, so the old setting is not read.) */
    val languageAuto: Boolean get() = language.equals(AUTO, ignoreCase = true)
    /** Your last words were Tagalog (true) or English (false); null before any. */
    var spokeTagalog: Boolean?
        get() = if (p.contains("spoke.tagalog")) p.getBoolean("spoke.tagalog", true) else null
        set(v) = p.edit().apply { if (v == null) remove("spoke.tagalog") else putBoolean("spoke.tagalog", v) }.apply()

    /** How long arrows stay, in seconds; 0 = until you tap what they point at (or clear them). */
    var markHold: Int
        get() = p.getInt("mark.hold", 0)
        set(v) = p.edit().putInt("mark.hold", v.coerceIn(0, 600)).apply()

    /** [markHold] in milliseconds. Even "until I tap it" ends: an arrow forgotten for ten minutes goes. */
    val markMs: Long get() = if (markHold == 0) MARK_LIMIT_MS else markHold * 1000L

    /** The chat head, a small bubble over other apps: only when you turn it on. */
    var headOn: Boolean
        get() = p.getBoolean("head.on", false)
        set(v) = p.edit().putBoolean("head.on", v).apply()
    /** Where you left it. */
    var headSpot: com.tuc6.core.snap.HeadSpot
        get() = com.tuc6.core.snap.HeadSpot().let { d -> com.tuc6.core.snap.HeadSpot(p.getBoolean("head.right", d.right), p.getFloat("head.down", d.down)) }
        set(v) = p.edit().putBoolean("head.right", v.right).putFloat("head.down", v.down).apply()

    /** Jarvis remembers what you tell him about yourself ([com.tuc6.app.memory.Memories]). */
    var memoryOn: Boolean
        get() = p.getBoolean("memory.on", true)
        set(v) = p.edit().putBoolean("memory.on", v).apply()

    /** He speaks louder than the phone's volume alone would have him. */
    var loudVoice: Boolean
        get() = p.getBoolean("voice.loud", false)
        set(v) = p.edit().putBoolean("voice.loud", v).apply()
    /** How fast he speaks, against the phone's own setting. */
    var voicePace: Float
        get() = p.getFloat("voice.pace", 1f)
        set(v) = p.edit().putFloat("voice.pace", v.coerceIn(0.5f, 2f)).apply()

    /** Read typed answers aloud too (voice questions are always answered aloud). */
    var speak: Boolean
        get() = p.getBoolean("speak", false)
        set(v) = p.edit().putBoolean("speak", v).apply()

    /** The language you speak to TUC: Filipino (it also hears Taglish) or English. */
    var voiceLanguage: String
        get() = p.getString("voice.language", "fil-PH")!!
        set(v) = p.edit().putString("voice.language", v).apply()

    /** Orders are heard by Gemini (it knows Taglish and app names) instead of the phone's speech recognizer. */
    var smartEars: Boolean
        get() = p.getBoolean("voice.smart", true)
        set(v) = p.edit().putBoolean("voice.smart", v).apply()

    /** The phone's voice that reads Tagalog ("" = the best one it has). */
    var filipinoVoice: String
        get() = p.getString("voice.filipino", "")!!
        set(v) = p.edit().putString("voice.filipino", v).apply()

    /**
     * Listen for the wake word ("Jarvis, ...") while the phone is in use. On unless you turned it off:
     * it still needs the microphone to be allowed, and shows a notification with a switch. The name is
     * recognised on the phone; nothing is sent anywhere before it was heard.
     */
    var wakeOn: Boolean
        get() = p.getBoolean("wake.on", true)
        set(v) = p.edit().putBoolean("wake.on", v).apply()

    /** Names this person picked for words that were written down wrongly, "layb" → Live ([com.tuc6.core.hear.Hearing.Names.learned]). Newest last. */
    val namesLearned: Map<String, String>
        get() = p.getString("names.learned", "")!!.lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    fun learnName(heard: String, meant: String) {
        val all = (namesLearned - heard).toList() + (heard to meant)
        p.edit().putString("names.learned", all.takeLast(80).joinToString("\n") { "${it.first}\t${it.second}" }).apply()
    }
    fun forgetNames() = p.edit().remove("names.learned").apply()

    /** The name that wakes TUC. "Jarvis" is tuned on-device; other names are spelled for the model too. */
    var wakeName: String
        get() = p.getString("wake.name", "Jarvis")!!.ifBlank { "Jarvis" }
        set(v) = p.edit().putString("wake.name", v.trim()).apply()

    /** Optional Picovoice AccessKey (console.picovoice.ai); blank = TUC's own on-device ear, no key needed. */
    var picovoiceKey: String
        get() = p.getString("wake.picovoice", "")!!
        set(v) = p.edit().putString("wake.picovoice", v.trim()).apply()

    /** How readily the name is heard; HIGH unless the user turned it down (it woke by mistake). */
    var wakeSensitivity: com.tuc6.core.wake.WakeSensitivity
        get() = com.tuc6.core.wake.WakeSensitivity.parse(p.getString("wake.sensitivity", null))
        set(v) = p.edit().putString("wake.sensitivity", v.name).apply()

    /** How this user says the wake name, or null when nobody taught it (or it was for another name). */
    var learned: com.tuc6.app.wake.Learned?
        get() = com.tuc6.app.wake.Learned.parse(p.getString("wake.learned", null))?.takeIf { it.name.equals(wakeName, ignoreCase = true) }
        set(v) = p.edit().putString("wake.learned", v?.text()).apply()

    /** The chat's offer to fetch the phone's own ears was turned down. */
    var earsLater: Boolean
        get() = p.getBoolean("ear.later", false)
        set(v) = p.edit().putBoolean("ear.later", v).apply()

    /** Hear the name when it is only whispered, and lift whispers in orders and in Live. */
    var hearWhispers: Boolean
        get() = p.getBoolean("wake.whispers", true)
        set(v) = p.edit().putBoolean("wake.whispers", v).apply()

    /** Answer the name with a spoken "Yes?" (slower) instead of the quick chime. */
    var wakeSayReply: Boolean
        get() = p.getBoolean("wake.sayReply", false)
        set(v) = p.edit().putBoolean("wake.sayReply", v).apply()

    /** Most actions the agent takes for one order before it checks back. */
    var agentMaxSteps: Int
        get() = p.getInt("agent.steps", 20)
        set(v) = p.edit().putInt("agent.steps", v.coerceIn(3, 60)).apply()

    /** Hold [l] strongly: SharedPreferences keeps only a weak reference. */
    fun watch(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener) = p.registerOnSharedPreferenceChangeListener(l)
    fun unwatch(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener) = p.unregisterOnSharedPreferenceChangeListener(l)

    /** Use root (su) for the shell when Shizuku is not there. Turned on in the app, after su answered. */
    var useRoot: Boolean
        get() = p.getBoolean("power.root", false)
        set(v) = p.edit().putBoolean("power.root", v).apply()

    /** With the right to write secure settings, turn TUC back on in Accessibility whenever it is found off. */
    var keepOn: Boolean
        get() = p.getBoolean("power.keepOn", true)
        set(v) = p.edit().putBoolean("power.keepOn", v).apply()

    /** The last error that crashed or nearly crashed TUC, shown in the app (helps find what turns it off). */
    var lastCrash: String
        get() = p.getString("last.crash", "")!!
        set(v) = p.edit().putString("last.crash", v).commit().let { }

    private fun read(prefix: String): ProviderConfig? {
        val kind = p.getString("$prefix.kind", null) ?: return null
        return ProviderConfig(
            ProviderKind.valueOf(kind),
            p.getString("$prefix.base", "")!!,
            p.getString("$prefix.key", "")!!,
            p.getString("$prefix.model", "")!!,
        )
    }

    private fun write(prefix: String, c: ProviderConfig) {
        p.edit()
            .putString("$prefix.kind", c.kind.name)
            .putString("$prefix.base", c.baseUrl)
            .putString("$prefix.key", c.apiKey)
            .putString("$prefix.model", c.model)
            .apply()
    }

    companion object {
        const val AUTO = "Auto"
        const val MARK_LIMIT_MS = 10 * 60_000L
        /** Until the model list has been read; then the newest live model the key can use. */
        const val DEFAULT_LIVE_MODEL = "gemini-4-live"
    }
}

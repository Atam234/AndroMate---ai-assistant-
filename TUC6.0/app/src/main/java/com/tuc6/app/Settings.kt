package com.tuc6.app

import android.content.Context
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind

/**
 * Where the brain lives. Keys stay in app-private storage on the phone and go only to the
 * provider they belong to.
 */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("tuc6", Context.MODE_PRIVATE)

    var brain: ProviderConfig
        get() = read("brain") ?: ProviderConfig.PRESETS.getValue("Claude (Anthropic)")
        set(v) = write("brain", v)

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
        get() = p.getString("language", "the language of the question (Filipino/Tagalog, English or Taglish)")!!
        set(v) = p.edit().putString("language", v).apply()

    /** Seconds before marks remove themselves (bigarrow: every arrow ends by itself). */
    var markSeconds: Int
        get() = p.getInt("mark.seconds", 12)
        set(v) = p.edit().putInt("mark.seconds", v.coerceIn(3, 120)).apply()

    /** Read typed answers aloud too (voice questions are always answered aloud). */
    var speak: Boolean
        get() = p.getBoolean("speak", false)
        set(v) = p.edit().putBoolean("speak", v).apply()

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
        const val DEFAULT_LIVE_MODEL = "gemini-live-2.5-flash-preview"
    }
}

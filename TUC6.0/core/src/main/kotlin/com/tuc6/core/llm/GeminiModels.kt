package com.tuc6.core.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Gemini as TUC's own brain, set up from the user's Google account. Google renames and retires
 * Gemini models every few months, so TUC never relies on one fixed name: it reads the list of
 * models the user's key can call and picks the newest one that fits.
 */
object GeminiModels {
    const val BASE_URL = "https://generativelanguage.googleapis.com"
    const val LIST_URL = "$BASE_URL/v1beta/models?pageSize=1000"

    /** Google's moving aliases: always a current model, used until the list has been read. */
    const val FAST_ALIAS = "gemini-flash-latest"
    const val SMART_ALIAS = "gemini-pro-latest"
    const val LITE_ALIAS = "gemini-flash-lite-latest"

    /** FAST: Flash (quick, generous free limit). SMART: Pro (points better, slower, small free limit). */
    enum class Tier { FAST, SMART }

    data class Model(val id: String, val methods: Set<String>)

    /**
     * A Gemini API key as Google AI Studio gives it: an auth key ("AQ.…", every new key since 28 May
     * 2026) or an older standard key ("AIza…"). One cut short on the screen ("AQ.Ab8R…ORRg") is not a key.
     */
    private val KEY = Regex("(?<![0-9A-Za-z_\\-])(?:AQ\\.[0-9A-Za-z_\\-]++(?:\\.[0-9A-Za-z_\\-]++)*+|AIza[0-9A-Za-z_\\-]{35,}+)(?![0-9A-Za-z_\\-]|…|\\.\\.)")
    private const val KEY_MIN = 30
    private val TOKEN = Regex("[0-9A-Za-z_\\-.=+/~]{20,500}")

    private val BRAIN = Regex("^gemini-(\\d+(?:\\.\\d+)?)-(flash|pro)(?:-(.+))?$")
    private val VERSION = Regex("^gemini-(?:live-)?(\\d+(?:\\.\\d+)?)")

    /** Variants that are not a general brain: images, speech, embeddings, small or special models. */
    private val NOT_A_BRAIN = listOf("lite", "image", "tts", "audio", "live", "embedding", "exp", "robotics", "computer", "dialog", "search", "nano")

    /** The key in [text] (a copied AI Studio key, maybe with spaces or a label around it), if any. */
    fun findKey(text: String?): String? = text?.let { t -> KEY.findAll(t).map { it.value }.firstOrNull { it.length >= KEY_MIN } }

    /**
     * What the user says is the key ("Paste the key"): a known key, else any single key-like word.
     * Google changes the look of its keys, so Google decides whether it is good, not TUC.
     */
    fun pastedKey(text: String?): String? = findKey(text) ?: text?.trim()?.trim('"', '\'')?.takeIf { TOKEN.matches(it) }

    fun parse(json: String): List<Model> {
        val root = JsonTools.json.parseToJsonElement(json) as? JsonObject ?: return emptyList()
        val models = root["models"] as? JsonArray ?: return emptyList()
        return models.mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.content?.removePrefix("models/") ?: return@mapNotNull null
            val methods = (o["supportedGenerationMethods"] as? JsonArray)?.map { it.jsonPrimitive.content }?.toSet().orEmpty()
            Model(name, methods)
        }
    }

    /** "gemini-3.8-flash" → 3.8; aliases ("…-latest") count as newest. Null when there is no number. */
    fun version(id: String): Double? =
        if (id.endsWith("-latest")) 99.0 else VERSION.find(id)?.groupValues?.get(1)?.toDoubleOrNull()

    /** Gemini 3 and newer think by level and want their default temperature. */
    fun modern(id: String): Boolean = (version(id) ?: 0.0) >= 3.0

    /** The newest stable model of the tier (a preview only when no stable one is there). */
    fun pickBrain(models: List<Model>, tier: Tier): String? {
        val usable = models.filter { "generateContent" in it.methods }
        fun best(family: String): String? = usable.mapNotNull { m ->
            val g = BRAIN.find(m.id) ?: return@mapNotNull null
            val suffix = g.groupValues[3]
            if (g.groupValues[2] != family || NOT_A_BRAIN.any { it in suffix }) return@mapNotNull null
            Triple(m.id, g.groupValues[1].toDouble(), "preview" !in suffix)
        }.sortedWith(compareByDescending<Triple<String, Double, Boolean>> { it.third }.thenByDescending { it.second }.thenBy { it.first.length })
            .firstOrNull()?.first
        val ids = usable.map { it.id }.toSet()
        return when (tier) {
            Tier.FAST -> best("flash") ?: FAST_ALIAS.takeIf { it in ids }
            Tier.SMART -> best("pro") ?: SMART_ALIAS.takeIf { it in ids } ?: best("flash") ?: FAST_ALIAS.takeIf { it in ids }
        }
    }

    /** Models to try in turn when signing in: the tier's best, then Flash, then Google's own alias. */
    fun candidates(models: List<Model>, tier: Tier): List<String> =
        listOfNotNull(pickBrain(models, tier), pickBrain(models, Tier.FAST), FAST_ALIAS).distinct()

    /**
     * The models that stand in for one another at run time: Google counts the free limit per model,
     * so when one is used up or busy the next still answers. Pointing and orders start with the
     * tier's best model; [chat] (words only) starts with Flash-Lite, which is the quickest and has
     * the largest free limit, and so leaves Flash for pointing. With SMART, chat starts with Flash.
     * [ids]: the key's models, empty until the list has been read.
     */
    fun lineup(ids: List<String>, tier: Tier, chat: Boolean = false): List<String> {
        fun newest(lite: Boolean): List<String> = ids.mapNotNull { id ->
            val g = BRAIN.find(id) ?: return@mapNotNull null
            val suffix = g.groupValues[3]
            val plain = if (lite) suffix.startsWith("lite") else true
            val rest = if (lite) suffix.removePrefix("lite") else suffix
            if (g.groupValues[2] != "flash" || !plain || NOT_A_BRAIN.any { it in rest }) null
            else Triple(id, g.groupValues[1].toDouble(), "preview" !in rest)
        }.sortedWith(compareByDescending<Triple<String, Double, Boolean>> { it.third }.thenByDescending { it.second }.thenBy { it.first.length })
            .distinctBy { it.second }.map { it.first }
        val flash = newest(lite = false).ifEmpty { listOf(FAST_ALIAS) }
        val lite = newest(lite = true).ifEmpty { listOf(LITE_ALIAS) }
        val first = when {
            chat && tier == Tier.FAST -> listOf(lite.first(), flash.first())
            tier == Tier.SMART && !chat -> listOfNotNull(pickBrain(ids.map { Model(it, setOf("generateContent")) }, tier), flash.first(), lite.first())
            else -> listOf(flash.first(), lite.first())
        }
        return (first + flash.drop(1).take(1) + lite.drop(1).take(1)).distinct()
    }

    /** Live models with another job than talking with someone. */
    private val NOT_A_TALKER = listOf("transcribe", "translate", "tts", "image", "robotics", "thinking", "exp", "computer", "music", "embedding")
    /** Used until the key's own list has been read, and after it. */
    private val TALKERS = listOf("gemini-4-live", "gemini-3.8-live")
    const val WRITER = "gemini-3.5-transcribe-live"

    private fun newestFirst(ids: List<String>) = ids.sortedWith(
        compareByDescending<String> { "preview" !in it }.thenByDescending { version(it) ?: 0.0 }.thenBy { it.length },
    )

    /** The key's models that work over the Live API. */
    fun live(models: List<Model>): List<String> = models.filter { "bidiGenerateContent" in it.methods && it.id.startsWith("gemini") }.map { it.id }

    /** The newest model to talk with live, or null when the key has none. */
    fun pickLive(models: List<Model>): String? = newestFirst(live(models).filter { id -> NOT_A_TALKER.none { it in id } }).firstOrNull()

    /** Models to talk with live, one standing in for the other. [mine]: the one in the settings; [ids]: the key's live models. */
    fun talkers(mine: String, ids: List<String>): List<String> {
        val own = newestFirst(ids.filter { id -> NOT_A_TALKER.none { it in id } })
        return (listOf(mine).filter { it.isNotBlank() && (own.isEmpty() || it in own) } + own + if (own.isEmpty()) TALKERS else emptyList()).distinct().take(4)
    }

    /** The model that writes down speech while it is spoken. */
    fun writer(ids: List<String>): String = newestFirst(ids.filter { "transcribe" in it && "live" in it }).firstOrNull() ?: WRITER

    /** "gemini-3.8-flash" → "Gemini 3.8 Flash", for the screen. */
    fun pretty(id: String): String = id.split('-').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}

package com.tuc6.core.live

import com.tuc6.core.llm.JsonTools
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/** Something Gemini Live may ask TUC to do. [params]: name to description; the first is required. */
class LiveTool(val name: String, val description: String, val params: List<Pair<String, String>> = emptyList(), /** Go on talking meanwhile. */ val meanwhile: Boolean = false)

/** What a tool did. [quiet]: nothing to say about it, the user sees it. */
class LiveResult(val text: String, val quiet: Boolean = false)

/** What helps to hear this person on this phone: the languages (BCP-47) and the names they may say. */
class HearingHints(val languages: List<String> = emptyList(), val names: List<String> = emptyList())

/** One message from Gemini Live, already read. */
class LiveMessage(
    val ready: Boolean = false,
    /** The words so far of what is being said; each one replaces the last. */
    val interim: String? = null,
    /** Words that will not change any more; each one goes after the last. */
    val heard: String? = null,
    /** The words of the voice that is answering. */
    val said: String? = null,
    val sound: List<ByteArray> = emptyList(),
    val interrupted: Boolean = false,
    val turnOver: Boolean = false,
    val calls: List<Call> = emptyList(),
    val cancelled: List<String> = emptyList(),
    /** The server hangs up in this many milliseconds. */
    val leavingInMs: Long? = null,
    /** The conversation can be picked up again with this. */
    val handle: String? = null,
    val error: String? = null,
) {
    class Call(val id: String, val name: String, val args: Map<String, String>)
    /** Gemini is working on an answer (or gives one): the line is alive. */
    val alive: Boolean get() = interim != null || heard != null || said != null || sound.isNotEmpty() || turnOver || calls.isNotEmpty()
}

/**
 * The messages of the Gemini Live API (BidiGenerateContent), named as in Google's published schema.
 * Two uses: a conversation ([talk]) and writing down one spoken order while it is said ([write]).
 */
object LiveWire {
    private const val PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val RATE_IN = 16_000
    const val RATE_OUT = 24_000
    /** More names than this make the hearing worse, not better. */
    private const val MOST_NAMES = 100

    fun url(server: String): String = server.trimEnd('/') + PATH

    /** How much is asked for at the start. When a model refuses something, the next level asks for less. */
    enum class Level { FULL, SAFE, PLAIN }

    fun write(model: String, hints: HearingHints, level: Level): String = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/$model")
            putJsonObject("generationConfig") { putJsonArray("responseModalities") { add(JsonPrimitive("TEXT")) } }
            putJsonObject("inputAudioTranscription") { if (level != Level.PLAIN) hints(hints, names = level == Level.FULL) }
        }
    }.toString()

    fun talk(model: String, voice: String, system: String, tools: List<LiveTool>, hints: HearingHints, level: Level, handle: String?): String = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/$model")
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
                putJsonObject("speechConfig") { putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) } } }
            }
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
            putJsonObject("outputAudioTranscription") {}
            if (level != Level.PLAIN) {
                putJsonObject("inputAudioTranscription") { if (level == Level.FULL) hints(hints, names = true) }
                // Without these two, a talk with pictures is cut off after two minutes.
                putJsonObject("contextWindowCompression") { putJsonObject("slidingWindow") {} }
                putJsonObject("sessionResumption") { if (handle != null) put("handle", handle) }
            }
            if (level == Level.FULL) putJsonObject("realtimeInputConfig") {
                putJsonObject("automaticActivityDetection") {
                    put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                    put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                    put("prefixPaddingMs", 240) // the first syllable of a quiet start
                    put("silenceDurationMs", 550) // answers soon, yet a breath does not end your turn
                }
                put("turnCoverage", "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO")
            }
            if (tools.isNotEmpty()) putJsonArray("tools") {
                addJsonObject { putJsonArray("functionDeclarations") { tools.forEach { t -> addJsonObject { declare(t, level) } } } }
            }
        }
    }.toString()

    private fun JsonObjectBuilder.hints(h: HearingHints, names: Boolean) {
        if (h.languages.isNotEmpty()) putJsonArray("languageCodes") { h.languages.forEach { add(JsonPrimitive(it)) } }
        if (names && h.names.isNotEmpty()) putJsonArray("customVocabulary") { h.names.distinct().take(MOST_NAMES).forEach { add(JsonPrimitive(it.take(40))) } }
    }

    private fun JsonObjectBuilder.declare(t: LiveTool, level: Level) {
        put("name", t.name)
        put("description", t.description)
        if (level == Level.FULL) put("behavior", if (t.meanwhile) "NON_BLOCKING" else "BLOCKING")
        if (t.params.isNotEmpty()) putJsonObject("parameters") {
            put("type", "OBJECT")
            putJsonObject("properties") { t.params.forEach { (n, d) -> putJsonObject(n) { put("type", "STRING"); put("description", d) } } }
            putJsonArray("required") { add(JsonPrimitive(t.params.first().first)) }
        }
    }

    private fun input(put: JsonObjectBuilder.() -> Unit) = buildJsonObject { putJsonObject("realtimeInput", put) }.toString()
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    fun sound(pcm: ShortArray): String {
        val b = ByteArray(pcm.size * 2)
        for (i in pcm.indices) { b[2 * i] = pcm[i].toByte(); b[2 * i + 1] = (pcm[i].toInt() shr 8).toByte() }
        return input { putJsonObject("audio") { put("data", b64(b)); put("mimeType", "audio/pcm;rate=$RATE_IN") } }
    }
    fun picture(jpeg: ByteArray): String = input { putJsonObject("video") { put("data", b64(jpeg)); put("mimeType", "image/jpeg") } }
    fun text(t: String): String = input { put("text", t) }
    /** Nothing more is coming: write down what there is now, without waiting for a silence. */
    fun endOfSound(): String = input { put("audioStreamEnd", true) }

    fun answer(call: LiveMessage.Call, r: LiveResult, level: Level): String = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                addJsonObject {
                    put("id", call.id); put("name", call.name)
                    putJsonObject("response") { put("result", r.text) }
                    if (level == Level.FULL && r.quiet) put("scheduling", "SILENT")
                }
            }
        }
    }.toString()

    fun read(text: String): LiveMessage? {
        val root = runCatching { JsonTools.json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val sc = root["serverContent"]
        val update = root["sessionResumptionUpdate"]
        fun words(k: String) = (JsonTools.at(sc, k, "text") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
        return LiveMessage(
            ready = "setupComplete" in root,
            interim = words("interimInputTranscription"),
            heard = words("inputTranscription"),
            said = words("outputTranscription"),
            sound = (JsonTools.at(sc, "modelTurn", "parts") as? JsonArray).orEmpty().mapNotNull { p ->
                JsonTools.path(p, "inlineData", "data").takeIf { it.isNotEmpty() }?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
            },
            interrupted = JsonTools.path(sc, "interrupted") == "true",
            turnOver = JsonTools.path(sc, "turnComplete") == "true",
            calls = (JsonTools.at(root, "toolCall", "functionCalls") as? JsonArray).orEmpty().map { c ->
                val args = (JsonTools.at(c, "args") as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
                LiveMessage.Call(JsonTools.path(c, "id"), JsonTools.path(c, "name"), args)
            },
            cancelled = (JsonTools.at(root, "toolCallCancellation", "ids") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            leavingInMs = root["goAway"]?.let { millis(JsonTools.path(it, "timeLeft")) },
            handle = JsonTools.path(update, "newHandle").takeIf { it.isNotEmpty() && JsonTools.path(update, "resumable") == "true" },
            error = JsonTools.errorMessage(root),
        )
    }

    /** "50s", "1.5s" */
    private fun millis(t: String): Long = ((t.removeSuffix("s").toDoubleOrNull() ?: 0.0) * 1000).toLong()
}

/** The words of one turn as they come in: some still change, the settled ones do not. */
class LiveWords(/** The settled pieces are whole sentences, not syllables. */ private val sentences: Boolean) {
    private val settled = StringBuilder()
    private var open = ""
    val text: String get() = join(settled.toString(), open).replace(SPACES, " ").trim()
    val blank: Boolean get() = text.isEmpty()
    /** Everything so far is settled. */
    val sure: Boolean get() = open.isBlank() && settled.isNotBlank()

    fun open(words: String) { open = words }
    fun settle(words: String) { val all = join(settled.toString(), words); settled.setLength(0); settled.append(all); open = "" }
    fun clear() { settled.setLength(0); open = "" }

    private fun join(a: String, b: String) = if (sentences && a.isNotBlank() && b.isNotBlank()) a.trimEnd() + " " + b.trimStart() else a + b
    private companion object { val SPACES = Regex("\\s+") }
}

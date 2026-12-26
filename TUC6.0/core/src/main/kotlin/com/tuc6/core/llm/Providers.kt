package com.tuc6.core.llm

import com.tuc6.core.grounding.CoordSpace
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * The brain is any LLM behind an API; TUC supplies the eyes and the finger. Three wire formats
 * cover nearly everything (AndroMate's multi-provider idea): OpenAI-compatible chat completions
 * (OpenAI, OpenRouter, Groq, Together, Ollama, LM Studio, and vLLM serving UGround or Qwen-VL),
 * Google Gemini, and Anthropic Claude.
 */
enum class ProviderKind { OPENAI_COMPATIBLE, GEMINI, ANTHROPIC }

data class ProviderConfig(
    val kind: ProviderKind,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val maxTokens: Int = 2048,
) {
    companion object {
        val PRESETS: Map<String, ProviderConfig> = linkedMapOf(
            "Gemini (Google)" to ProviderConfig(ProviderKind.GEMINI, GeminiModels.BASE_URL, "", GeminiModels.FAST_ALIAS),
            "Claude (Anthropic)" to ProviderConfig(ProviderKind.ANTHROPIC, "https://api.anthropic.com", "", "claude-opus-5-5"),
            "OpenAI" to ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "https://api.openai.com/v1", "", "gpt-4o"),
            "OpenRouter" to ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "https://openrouter.ai/api/v1", "", "qwen/qwen2.5-vl-72b-instruct"),
            "Groq" to ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1", "", "meta-llama/llama-4-scout-17b-16e-instruct"),
            "Ollama (LAN)" to ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://192.168.1.10:11434/v1", "ollama", "qwen2.5vl:7b"),
            "UGround on vLLM (grounder)" to ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, "http://192.168.1.10:8000/v1", "none", "osunlp/UGround-V1-7B"),
        )
    }
}

/** How long Gemini may think before it answers. MINIMAL answers soonest; NONE leaves it to the model. */
enum class Thinking(val wire: String) { MINIMAL("minimal"), LOW("low"), NONE("") }

/** One question with one picture. */
class VisionRequest(
    val system: String,
    val userText: String,
    val jpeg: ByteArray?,
    val imageWidth: Int,
    val imageHeight: Int,
    val thinking: Thinking = Thinking.LOW,
    /** Sound to listen to, as a WAV file (Gemini only). */
    val wav: ByteArray? = null,
    /** Someone is waiting for a spoken reply: another model is asked too after this long without a word, 0: the usual wait. */
    val patienceMs: Long = 0,
    /** Room for a long reply, where the usual is too little. */
    val maxTokens: Int = 0,
)

fun interface HttpTransport {
    /** POST [body] as JSON to [url]; returns the response body or throws [LlmException]. */
    fun post(url: String, headers: Map<String, String>, body: String): String

    /** The same, handing over each line of the response as it arrives. */
    fun lines(url: String, headers: Map<String, String>, body: String, onLine: (String) -> Unit) =
        post(url, headers, body).lineSequence().forEach(onLine)
}

/** [body]: the provider's whole answer (it says how long to wait). [retryAt]: when to ask again, if known. */
class LlmException(message: String, val status: Int = 0, val body: String = "", val retryAt: Long? = null) : Exception(message)

/** A request ready for the wire: URL, headers, JSON body. Pure, so it is tested without a network. */
data class WireRequest(val url: String, val headers: Map<String, String>, val body: JsonObject)

object Wire {
    const val ANTHROPIC_VERSION = "2026-10-21"

    /** The scale this provider's model gives coordinates in, for the image as sent. */
    fun coordSpace(cfg: ProviderConfig, w: Int, h: Int): CoordSpace = when (cfg.kind) {
        ProviderKind.ANTHROPIC -> CoordSpace.Pixels(w, h)
        ProviderKind.GEMINI -> CoordSpace.ThousandYX
        ProviderKind.OPENAI_COMPATIBLE -> CoordSpace.Thousand
    }

    /**
     * Gemini's thinking is paid out of maxOutputTokens: with 2048 a thinking model can spend it all
     * and return an empty answer. The answer itself stays short; the room is for the thinking.
     */
    const val GEMINI_MIN_OUTPUT = 8192

    /** [thinking] NONE leaves Gemini's thinking level out (for a model that does not take one). */
    fun build(cfg: ProviderConfig, req: VisionRequest, thinking: Thinking = req.thinking): WireRequest = when (cfg.kind) {
        ProviderKind.OPENAI_COMPATIBLE -> openAi(cfg, req)
        ProviderKind.GEMINI -> gemini(cfg, req, thinking)
        ProviderKind.ANTHROPIC -> anthropic(cfg, req)
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    /** UGround says it three times: temperature zero for grounding. Most VLMs point better at 0 too. */
    private fun openAi(cfg: ProviderConfig, req: VisionRequest) = WireRequest(
        cfg.baseUrl.trimEnd('/') + "/chat/completions",
        mapOf("Authorization" to "Bearer ${cfg.apiKey}", "Content-Type" to "application/json"),
        buildJsonObject {
            put("model", cfg.model)
            put("temperature", 0)
            put("max_tokens", maxOf(cfg.maxTokens, req.maxTokens))
            putJsonArray("messages") {
                if (req.system.isNotBlank()) addJsonObject { put("role", "system"); put("content", req.system) }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        req.jpeg?.let { j ->
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") { put("url", "data:image/jpeg;base64,${b64(j)}") }
                            }
                        }
                        addJsonObject { put("type", "text"); put("text", req.userText) }
                    }
                }
            }
        },
    )

    /**
     * Gemini 3 and newer: default temperature (Google warns that 0 can make them loop) and a light
     * thinking level, so the arrow comes quickly. Older models: temperature 0, and Flash skips its
     * thinking when the question asks for the quickest answer.
     */
    private fun gemini(cfg: ProviderConfig, req: VisionRequest, thinking: Thinking) = WireRequest(
        cfg.baseUrl.trimEnd('/') + "/v1beta/models/${cfg.model}:generateContent",
        mapOf("x-goog-api-key" to cfg.apiKey, "Content-Type" to "application/json"),
        buildJsonObject {
            if (req.system.isNotBlank()) putJsonObject("systemInstruction") {
                putJsonArray("parts") { addJsonObject { put("text", req.system) } }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        req.jpeg?.let { j -> addJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", b64(j)) } } }
                        req.wav?.let { w -> addJsonObject { putJsonObject("inline_data") { put("mime_type", "audio/wav"); put("data", b64(w)) } } }
                        addJsonObject { put("text", req.userText) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("maxOutputTokens", maxOf(cfg.maxTokens, req.maxTokens, GEMINI_MIN_OUTPUT))
                if (GeminiModels.modern(cfg.model)) {
                    if (thinking != Thinking.NONE) putJsonObject("thinkingConfig") { put("thinkingLevel", thinking.wire) }
                } else {
                    put("temperature", 0)
                    if (thinking == Thinking.MINIMAL && "-2.5-flash" in cfg.model) putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
                }
            }
        },
    )

    /**
     * Messages API. No temperature (API version 2026-10-21 rejects sampling parameters); the image
     * goes before the text; coordinates are asked for in pixels of the image as sent.
     */
    private fun anthropic(cfg: ProviderConfig, req: VisionRequest) = WireRequest(
        cfg.baseUrl.trimEnd('/') + "/v1/messages",
        mapOf(
            "x-api-key" to cfg.apiKey, "anthropic-version" to ANTHROPIC_VERSION, "Content-Type" to "application/json",
            "anthropic-beta" to "server-side-fallback-2026-07-01",
        ),
        buildJsonObject {
            put("model", cfg.model)
            put("max_tokens", maxOf(cfg.maxTokens, req.maxTokens))
            // Pointing is interactive: low effort keeps the arrow quick. Raise it for hard screens.
            putJsonObject("output_config") { put("effort", "low") }
            // If a safety classifier declines, the server retries on a suitable model instead of failing.
            put("fallbacks", "default")
            if (req.system.isNotBlank()) put("system", req.system)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        req.jpeg?.let { j ->
                            addJsonObject {
                                put("type", "image")
                                putJsonObject("source") { put("type", "base64"); put("media_type", "image/jpeg"); put("data", b64(j)) }
                            }
                        }
                        addJsonObject { put("type", "text"); put("text", req.userText) }
                    }
                }
            }
        },
    )

    /** Gemini's text parts (thoughts left out). */
    private fun geminiParts(root: JsonElement): String {
        JsonTools.path(root, "promptFeedback", "blockReason").takeIf { it.isNotBlank() }?.let { throw LlmException("Gemini blocked the request ($it).") }
        val parts = JsonTools.at(root, "candidates", 0, "content", "parts") as? JsonArray
        return parts.orEmpty().filter { JsonTools.path(it, "thought") != "true" }.joinToString("") { JsonTools.path(it, "text") }
    }

    /** An empty answer says why instead of passing silently. */
    private fun geminiText(root: JsonElement): String {
        val text = geminiParts(root)
        if (text.isNotBlank()) return text
        val why = JsonTools.path(root, "candidates", 0, "finishReason")
        if (why.isNotBlank() && why != "STOP") throw LlmException("Gemini gave no answer (finishReason $why).")
        return text
    }

    /** The same request, answered piece by piece while Gemini writes (server-sent events). */
    fun streamed(w: WireRequest) = w.copy(url = w.url.replace(":generateContent", ":streamGenerateContent") + "?alt=sse")

    /** One line of a streamed answer: its piece of text, or "" for a line that carries none. */
    fun streamedText(line: String): String {
        if (!line.startsWith("data:")) return ""
        val root = parse(line.removePrefix("data:").trim())
        JsonTools.errorMessage(root)?.let { throw LlmException(it, JsonTools.path(root, "error", "code").toIntOrNull() ?: 0, line) }
        return geminiParts(root)
    }

    private fun parse(body: String): JsonElement =
        runCatching { JsonTools.json.parseToJsonElement(body) }.getOrElse { throw LlmException("not JSON: ${body.take(200)}") }

    /** The answer text, whichever format it came back in. */
    fun text(cfg: ProviderConfig, body: String): String {
        val root = parse(body)
        JsonTools.errorMessage(root)?.let { throw LlmException(it) }
        return when (cfg.kind) {
            ProviderKind.OPENAI_COMPATIBLE -> JsonTools.path(root, "choices", 0, "message", "content")
            ProviderKind.GEMINI -> geminiText(root)
            ProviderKind.ANTHROPIC -> {
                if (JsonTools.path(root, "stop_reason") == "refusal") throw LlmException("The model declined this request.")
                JsonTools.joinTexts(JsonTools.at(root, "content"), onlyType = "text")
            }
        }
    }
}

/**
 * Sends a [VisionRequest] to the brain and returns the reply text.
 *
 * Gemini: [backups] are other models of the same key, asked in turn ([Relay]) when the first is
 * used up, busy or silent. Without backups, and for every other provider, a busy server or a
 * dropped connection is tried once more and a slow call gets a twin ([Hedge], after Nus' hedge.js).
 */
class LlmClient(
    private val cfg: ProviderConfig,
    private val http: HttpTransport,
    private val hedge: Hedge = Hedge(),
    private val backups: List<String> = emptyList(),
    private val pool: ModelPool = ModelPool(),
    private val relay: Relay = Relay(),
) {
    val config: ProviderConfig get() = cfg
    private val line = (listOf(cfg.model) + backups).distinct()

    fun ask(req: VisionRequest): String {
        if (cfg.kind != ProviderKind.GEMINI) return hedge.run { post(Wire.build(cfg, req)) }
        if (line.size == 1) return hedge.run { gemini(cfg.model, req) { post(it) } }
        return relay.run(line, pool, patienceMs = req.patienceMs) { m -> gemini(m, req) { post(it) } }
    }

    /**
     * Like [ask], but [onText] gets the answer so far each time more of it arrives (from Gemini;
     * other providers hand it over whole). Called from a background thread.
     */
    fun stream(req: VisionRequest, onText: (String) -> Unit): String {
        if (cfg.kind != ProviderKind.GEMINI) return ask(req).also(onText)
        val floor = AtomicReference<Any?>() // whoever talks first keeps the floor
        return relay.run(line, pool, talking = { floor.get() != null }, patienceMs = req.patienceMs) { m ->
            val me = Any()
            try { gemini(m, req) { w -> listen(w, me, floor, onText) } } finally { floor.compareAndSet(me, null) }
        }
    }

    private fun post(w: WireRequest) = Wire.text(cfg, http.post(w.url, w.headers, w.body.toString()))

    private fun listen(w: WireRequest, me: Any, floor: AtomicReference<Any?>, onText: (String) -> Unit): String {
        val s = Wire.streamed(w)
        val all = StringBuilder()
        http.lines(s.url, s.headers, s.body.toString()) { line ->
            val piece = Wire.streamedText(line)
            if (piece.isEmpty()) return@lines
            if (floor.get() !== me && !floor.compareAndSet(null, me)) throw Relay.Superseded()
            onText(all.append(piece).toString())
        }
        if (all.isBlank()) throw LlmException("Gemini gave no answer.")
        return all.toString()
    }

    /** A model that does not take the thinking level says so once: it is asked again with the next one. */
    private fun gemini(model: String, req: VisionRequest, send: (WireRequest) -> String): String {
        // Pro has no "minimal", and whoever picked Pro wants it to think.
        val wanted = if ("pro" in model) maxOf(req.thinking, Thinking.LOW) else req.thinking
        while (true) {
            val level = pool.thinking(model, wanted)
            try {
                return send(Wire.build(cfg.copy(model = model), req, level))
            } catch (e: LlmException) {
                if (e.status != 400 || level == Thinking.NONE || "thinking" !in e.message.orEmpty().lowercase()) throw e
                pool.refused(model, level)
            }
        }
    }
}

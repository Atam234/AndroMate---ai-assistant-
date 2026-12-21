package com.tuc6.core.llm

import com.tuc6.core.grounding.CoordSpace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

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

/** One question with one picture. */
class VisionRequest(val system: String, val userText: String, val jpeg: ByteArray?, val imageWidth: Int, val imageHeight: Int)

fun interface HttpTransport {
    /** POST [body] as JSON to [url]; returns the response body or throws [LlmException]. */
    fun post(url: String, headers: Map<String, String>, body: String): String
}

class LlmException(message: String, val status: Int = 0) : Exception(message)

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

    /** [thinking] false leaves Gemini's thinking level out (for a model that does not take one). */
    fun build(cfg: ProviderConfig, req: VisionRequest, thinking: Boolean = true): WireRequest = when (cfg.kind) {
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
            put("max_tokens", cfg.maxTokens)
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
     * Gemini 3 and newer: default temperature (Google warns that 0 can make them loop) and a low
     * thinking level, so the arrow comes quickly. Older models: temperature 0.
     */
    private fun gemini(cfg: ProviderConfig, req: VisionRequest, thinking: Boolean) = WireRequest(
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
                        addJsonObject { put("text", req.userText) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("maxOutputTokens", maxOf(cfg.maxTokens, GEMINI_MIN_OUTPUT))
                if (!GeminiModels.modern(cfg.model)) put("temperature", 0)
                else if (thinking) putJsonObject("thinkingConfig") { put("thinkingLevel", "low") }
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
            put("max_tokens", cfg.maxTokens)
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

    /** Gemini's text parts (thoughts left out); an empty answer says why instead of passing silently. */
    private fun geminiText(root: kotlinx.serialization.json.JsonElement): String {
        JsonTools.path(root, "promptFeedback", "blockReason").takeIf { it.isNotBlank() }?.let { throw LlmException("Gemini blocked the request ($it).") }
        val parts = JsonTools.at(root, "candidates", 0, "content", "parts") as? kotlinx.serialization.json.JsonArray
        val text = parts.orEmpty().filter { JsonTools.path(it, "thought") != "true" }.joinToString("") { JsonTools.path(it, "text") }
        if (text.isNotBlank()) return text
        val why = JsonTools.path(root, "candidates", 0, "finishReason")
        if (why.isNotBlank() && why != "STOP") throw LlmException("Gemini gave no answer (finishReason $why).")
        return text
    }

    /** The answer text, whichever format it came back in. */
    fun text(cfg: ProviderConfig, body: String): String {
        val root = runCatching { JsonTools.json.parseToJsonElement(body) }.getOrElse { throw LlmException("not JSON: ${body.take(200)}") }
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
 * Sends a [VisionRequest] to one provider and returns the reply text. A busy server or a dropped
 * connection is tried once more, and a request still unanswered after a while gets a twin
 * ([Hedge], after Nus' hedge.js); a used-up quota or a bad key is never retried.
 */
class LlmClient(private val cfg: ProviderConfig, private val http: HttpTransport, private val hedge: Hedge = Hedge()) {
    val config: ProviderConfig get() = cfg
    private var thinking = true

    fun ask(req: VisionRequest): String = try {
        send(req)
    } catch (e: LlmException) {
        // A Gemini model that does not take a thinking level says so once; ask again without it.
        if (cfg.kind != ProviderKind.GEMINI || e.status != 400 || !thinking || "thinking" !in e.message.orEmpty().lowercase()) throw e
        thinking = false
        send(req)
    }

    private fun send(req: VisionRequest): String {
        val w = Wire.build(cfg, req, thinking)
        val body = w.body.toString()
        return hedge.run { Wire.text(cfg, http.post(w.url, w.headers, body)) }
    }
}

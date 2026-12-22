package com.tuc6.app.live

import android.util.Base64
import com.tuc6.core.llm.JsonTools
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/**
 * A live voice conversation with Gemini that can point. Audio goes up as 16 kHz PCM, frames as
 * JPEG (paced by the caller), the model's voice comes back as 24 kHz PCM. The model gets one
 * tool, point_at(description), which TUC answers by grounding the description on the latest
 * frame and drawing the arrow: a live model that answers well, and now also shows where.
 */
class GeminiLive(
    private val apiKey: String,
    private val model: String,
    private val system: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onAudio(pcm: ByteArray)
        fun onInterrupted()
        fun onTranscript(text: String)
        /** Point at [description]; return a short result for the model (found or not, and what). */
        fun onPointAt(description: String, shape: String): String
        fun onClosed(reason: String)
    }

    private val http = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private var ws: WebSocket? = null
    @Volatile var ready = false
        private set

    fun connect() {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val req = Request.Builder().url(url).header("x-goog-api-key", apiKey).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup().toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ready = false; listener.onClosed(t.message ?: "connection failed")
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { ready = false; listener.onClosed(reason.ifBlank { "closed ($code)" }) }
        })
    }

    fun sendAudio(pcm16k: ByteArray) {
        if (!ready) return
        ws?.send(buildJsonObject {
            putJsonObject("realtimeInput") { putJsonObject("audio") { put("data", b64(pcm16k)); put("mimeType", "audio/pcm;rate=16000") } }
        }.toString())
    }

    fun sendFrame(jpeg: ByteArray) {
        if (!ready) return
        ws?.send(buildJsonObject {
            putJsonObject("realtimeInput") { putJsonObject("video") { put("data", b64(jpeg)); put("mimeType", "image/jpeg") } }
        }.toString())
    }

    fun sendText(text: String) {
        ws?.send(buildJsonObject {
            putJsonObject("realtimeInput") { put("text", text) }
        }.toString())
    }

    fun close() { ready = false; ws?.close(1000, "bye"); ws = null; http.dispatcher.executorService.shutdown() }

    private fun setup(): JsonObject = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/$model")
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) }
                putJsonObject("speechConfig") { putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", "Leda") } } }
            }
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system + ACCENT) } } }
            putJsonObject("outputAudioTranscription") {}
            putJsonArray("tools") {
                addJsonObject {
                    putJsonArray("functionDeclarations") {
                        addJsonObject {
                            put("name", "point_at")
                            put("description", "Draw a big arrow on the user's screen or camera view at something you can see. Call it whenever you mention where something is.")
                            putJsonObject("parameters") {
                                put("type", "OBJECT")
                                putJsonObject("properties") {
                                    putJsonObject("description") { put("type", "STRING"); put("description", "The thing, with its words or look and where it is, e.g. 'the blue Send button at the bottom right'.") }
                                    putJsonObject("shape") { put("type", "STRING"); put("description", "ARROW, CIRCLE or BOX. Default ARROW.") }
                                }
                                putJsonArray("required") { add(kotlinx.serialization.json.JsonPrimitive("description")) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handle(text: String) {
        val root = runCatching { JsonTools.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        if ("setupComplete" in root) { ready = true; listener.onReady(); return }
        root["serverContent"]?.let { sc ->
            if (JsonTools.path(sc, "interrupted") == "true") listener.onInterrupted()
            JsonTools.path(sc, "outputTranscription", "text").takeIf { it.isNotBlank() }?.let(listener::onTranscript)
            val parts = JsonTools.at(sc, "modelTurn", "parts") as? kotlinx.serialization.json.JsonArray
            parts?.forEach { p ->
                val data = JsonTools.path(p, "inlineData", "data")
                if (data.isNotEmpty()) listener.onAudio(Base64.decode(data, Base64.DEFAULT))
            }
        }
        // Grounding takes a network round trip: answer tools off the socket's reader thread.
        (JsonTools.at(root, "toolCall", "functionCalls") as? kotlinx.serialization.json.JsonArray)?.let { calls -> kotlin.concurrent.thread(name = "tuc-tool") { answer(calls) } }
    }

    private fun answer(calls: kotlinx.serialization.json.JsonArray) {
        run {
            val responses = calls.map { c ->
                val id = JsonTools.path(c, "id"); val name = JsonTools.path(c, "name")
                val result = if (name == "point_at") {
                    listener.onPointAt(JsonTools.path(c, "args", "description"), JsonTools.path(c, "args", "shape").ifBlank { "ARROW" })
                } else "unknown tool"
                Triple(id, name, result)
            }
            ws?.send(buildJsonObject {
                putJsonObject("toolResponse") {
                    putJsonArray("functionResponses") {
                        responses.forEach { (id, name, result) ->
                            addJsonObject { put("id", id); put("name", name); putJsonObject("response") { put("result", result) } }
                        }
                    }
                }
            }.toString())
        }
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)

    private companion object {
        const val ACCENT = " When you speak Filipino or Taglish, sound like a native speaker from Manila: natural Tagalog " +
            "stress, vowels and rhythm, never an American accent."
    }
}

package com.tuc6.app

import com.tuc6.core.llm.JsonTools
import kotlinx.serialization.json.JsonElement
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import java.util.concurrent.CopyOnWriteArrayList

/** A stand-in for Google's Live API: keeps every message it got, and answers as [on] says. */
class FakeLive(private val on: (FakeLive.Line, JsonElement) -> Unit) {
    class Line(val number: Int, val ws: WebSocket) {
        val got = CopyOnWriteArrayList<JsonElement>()
        fun ready() { ws.send("""{"setupComplete":{}}""") }
        fun content(json: String) { ws.send("""{"serverContent":{$json}}""") }
        val setup get() = JsonTools.at(got.first(), "setup")
        val model get() = JsonTools.path(setup, "model").removePrefix("models/")
        fun sounds() = got.filter { JsonTools.at(it, "realtimeInput", "audio") != null }
        /** The loudest sample of the sound that came in. */
        fun loudest() = sounds().maxOf { m ->
            val b = java.util.Base64.getDecoder().decode(JsonTools.path(m, "realtimeInput", "audio", "data"))
            (0 until b.size / 2).maxOfOrNull { kotlin.math.abs(((b[it * 2 + 1].toInt() shl 8) or (b[it * 2].toInt() and 0xFF))) } ?: 0
        }
        fun pictures() = got.filter { JsonTools.at(it, "realtimeInput", "video") != null }
        fun answers() = got.mapNotNull { JsonTools.at(it, "toolResponse", "functionResponses", 0) }
        fun texts() = got.map { JsonTools.path(it, "realtimeInput", "text") }.filter { it.isNotEmpty() }
        @Volatile var closedByApp = false
    }
    val lines = CopyOnWriteArrayList<Line>()

    fun upgrade(): MockResponse = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        private lateinit var line: Line
        override fun onOpen(webSocket: WebSocket, response: Response) { line = Line(lines.size, webSocket); lines += line }
        override fun onMessage(webSocket: WebSocket, text: String) { val m = JsonTools.json.parseToJsonElement(text); line.got += m; on(line, m) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { line.closedByApp = true; webSocket.close(1000, null) }
    })

    companion object {
        fun isSetup(m: JsonElement) = JsonTools.at(m, "setup") != null
        fun isSound(m: JsonElement) = JsonTools.at(m, "realtimeInput", "audio") != null
        fun isEnd(m: JsonElement) = JsonTools.path(m, "realtimeInput", "audioStreamEnd") == "true"
    }
}

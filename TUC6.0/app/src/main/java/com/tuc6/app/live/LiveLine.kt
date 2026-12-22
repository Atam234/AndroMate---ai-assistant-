package com.tuc6.app.live

import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveWire
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One open line to the Gemini Live API. [onMessage] and [onEnd] run on the line's own thread and
 * must not block. [onEnd] comes exactly once unless [close] was called: the close code (or the HTTP
 * status when the line never opened, or 0), Google's words, and whether the line had been ready.
 */
internal class LiveLine(
    server: String, key: String, private val setup: String,
    private val onMessage: (LiveLine, LiveMessage) -> Unit,
    private val onEnd: (LiveLine, code: Int, reason: String, wasReady: Boolean) -> Unit,
) {
    @Volatile var ready = false; private set
    private val over = AtomicBoolean(false)
    private val ws: WebSocket = http.newWebSocket(
        Request.Builder().url(LiveWire.url(server)).header("x-goog-api-key", key).build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup) }
            override fun onMessage(webSocket: WebSocket, text: String) = got(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = got(bytes.utf8())
            // Google hung up. Without answering its close, the line would seem open for ever.
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); end(code, reason) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(code, reason)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(response?.code ?: 0, t.message ?: t.javaClass.simpleName)
        },
    )

    init { clock.schedule({ if (!ready && !over.get()) { ws.cancel(); end(0, "Gemini did not answer.") } }, OPEN_MS, TimeUnit.MILLISECONDS) }

    private fun got(text: String) {
        if (over.get()) return
        val m = LiveWire.read(text) ?: return
        if (m.error != null) { ws.close(1000, null); end(0, m.error!!); return }
        if (m.ready) ready = true
        onMessage(this, m)
    }

    private fun end(code: Int, reason: String) { if (over.compareAndSet(false, true)) { val was = ready; ready = false; onEnd(this, code, reason, was) } }

    fun send(message: String): Boolean = !over.get() && ws.send(message)

    /** Hangs up; nothing more is told. */
    fun close() { over.set(true); ready = false; ws.close(1000, null) }

    companion object {
        /** One client for all lines: a new line to the same server opens sooner. */
        private val http by lazy { OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(15, TimeUnit.SECONDS).build() }
        internal val clock by lazy { Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tuc-live-clock").apply { isDaemon = true } } }
        private const val OPEN_MS = 9_000L
    }
}

package com.tuc6.core.llm

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * Plain HttpURLConnection: present on Android and on the JVM, no extra library. An answer read to
 * its end leaves the connection open for the next question, which then skips the slow handshake.
 */
class UrlConnectionTransport(private val connectTimeoutMs: Int = 15_000, private val readTimeoutMs: Int = 90_000) : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): String =
        send(url, headers, body) { it.bufferedReader(Charsets.UTF_8).readText() }

    /** Not compressed: a compressed stream may be held back until it is complete. */
    override fun lines(url: String, headers: Map<String, String>, body: String, onLine: (String) -> Unit) =
        send(url, headers + ("Accept-Encoding" to "identity"), body) { it.bufferedReader(Charsets.UTF_8).forEachLine(onLine) }

    private fun <T> send(url: String, headers: Map<String, String>, body: String, read: (InputStream) -> T): T {
        val c = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = readTimeoutMs
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code in 200..299) return c.inputStream.use(read)
            val text = c.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val msg = runCatching { JsonTools.errorMessage(JsonTools.json.parseToJsonElement(text)) }.getOrNull()
            throw LlmException("HTTP $code: ${msg ?: text.take(300)}", code, text)
        } catch (e: LlmException) {
            throw e // the answer was read to its end: the connection is still good
        } catch (t: Throwable) {
            c.disconnect()
            throw t
        }
    }
}

package com.tuc6.core.llm

import java.net.HttpURLConnection
import java.net.URI

/** Plain HttpURLConnection: present on Android and on the JVM, no extra library. */
class UrlConnectionTransport(private val connectTimeoutMs: Int = 15_000, private val readTimeoutMs: Int = 90_000) : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): String {
        val c = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = readTimeoutMs
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JsonTools.errorMessage(JsonTools.json.parseToJsonElement(text)) }.getOrNull()
                throw LlmException("HTTP $code: ${msg ?: text.take(300)}", code)
            }
            return text
        } finally {
            c.disconnect()
        }
    }
}

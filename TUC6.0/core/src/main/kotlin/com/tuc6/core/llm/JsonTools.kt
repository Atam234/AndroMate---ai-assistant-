package com.tuc6.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Reading responses by field, tolerant of fields the APIs add later. */
object JsonTools {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun at(root: JsonElement?, vararg path: Any): JsonElement? {
        var e = root
        for (p in path) e = when {
            p is String && e is JsonObject -> e[p]
            p is Int && e is JsonArray -> e.getOrNull(p)
            else -> return null
        }
        return e
    }

    fun path(root: JsonElement?, vararg path: Any): String = (at(root, *path) as? JsonPrimitive)?.contentOrNull ?: ""

    fun joinTexts(arr: JsonElement?, onlyType: String? = null): String =
        (arr as? JsonArray).orEmpty()
            .filter { onlyType == null || path(it, "type") == onlyType }
            .joinToString("") { path(it, "text") }

    /** The error message of an OpenAI, Gemini or Anthropic error body, if it is one. */
    fun errorMessage(root: JsonElement): String? {
        val err = at(root, "error") ?: return null
        return (err as? JsonPrimitive)?.contentOrNull ?: path(err, "message").ifBlank { err.toString() }
    }
}

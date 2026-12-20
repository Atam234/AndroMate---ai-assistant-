package com.tuc6.core.llm

import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One model call, made sturdier the way Nus' hedge.js does it:
 *
 * - A busy or broken moment (HTTP 408, 425, 5xx, 529 "overloaded", a timeout, a dropped
 *   connection) is tried once more after a short pause.
 * - A call with no answer after [hedgeAfterMs] gets a twin; whichever answers first wins.
 * - A used-up quota (429), a bad key (401/403), an unknown model (404) or a bad request (400) is
 *   never retried: trying again only spends more of the quota and keeps the user waiting.
 * - At most [maxAttempts] calls in all.
 */
class Hedge(
    private val hedgeAfterMs: Long = 15_000,
    private val retryPauseMs: Long = 700,
    private val maxAttempts: Int = 2,
) {
    fun <T> run(call: () -> T): T {
        if (maxAttempts <= 1) return call()
        val pool = Executors.newFixedThreadPool(maxAttempts) { r -> Thread(r, "tuc-llm").apply { isDaemon = true } }
        try {
            val calls = ExecutorCompletionService<T>(pool)
            calls.submit(call)
            var started = 1
            var running = 1
            var first: Throwable? = null
            while (running > 0) {
                val done = if (started < maxAttempts) calls.poll(hedgeAfterMs, TimeUnit.MILLISECONDS) else calls.take()
                if (done == null) { calls.submit(call); started++; running++; continue }
                running--
                try {
                    return done.get()
                } catch (e: ExecutionException) {
                    val cause = e.cause ?: e
                    if (first == null) first = cause
                    if (running == 0 && started < maxAttempts && LlmErrors.retryable(cause)) {
                        Thread.sleep(retryPauseMs)
                        calls.submit(call); started++; running++
                    }
                }
            }
            throw first ?: IllegalStateException("no answer")
        } finally {
            pool.shutdownNow()
        }
    }
}

/** What went wrong with the AI, in words the user can act on (Tagalog, like the rest of TUC). */
object LlmErrors {
    private val RETRY_CODES = setOf(408, 425, 500, 502, 503, 504, 529)

    fun retryable(e: Throwable): Boolean {
        if (e is LlmException) {
            if (e.status in RETRY_CODES) return true
            if (e.status != 0) return false
            val m = e.message.orEmpty().lowercase()
            return "overloaded" in m || "unavailable" in m || "timeout" in m || "timed out" in m
        }
        return e is IOException
    }

    fun friendly(e: Throwable, model: String = ""): String {
        val m = e.message.orEmpty()
        val low = m.lowercase()
        val status = (e as? LlmException)?.status ?: 0
        return when {
            status == 429 || "resource_exhausted" in low || "quota" in low || "rate limit" in low ->
                "Ubos na ang quota ng AI key mo, o sunod-sunod ang tanong. Ang libreng Gemini ay may limit kada minuto at kada araw. Maghintay nang kaunti, o gumamit ng ibang key o model."
            status == 401 || status == 403 || "api key not valid" in low || "invalid api key" in low || "permission" in low ->
                "Mali o hindi aktibo ang API key. Buksan ang TUC6.0 at pindutin ang \"Subukan ang key\"."
            status == 404 || ("not found" in low && "model" in low) ->
                "Hindi kilala ang model${if (model.isNotBlank()) " na \"$model\"" else ""}. Palitan ito sa TUC6.0 → ADVANCED."
            status in RETRY_CODES || "overloaded" in low -> "Abala ang AI server ngayon. Subukan ulit pagkalipas ng ilang segundo."
            e is java.net.UnknownHostException || e is java.net.ConnectException -> "Walang internet, o hindi maabot ang AI server."
            e is java.net.SocketTimeoutException || "timed out" in low || "timeout" in low -> "Masyadong matagal sumagot ang AI. Subukan ulit, o pumili ng mas mabilis na model."
            "declined" in low || "blocked" in low || "safety" in low -> "Tumanggi ang AI sa tanong na ito. Subukang iba ang pagkakatanong."
            "finishreason" in low -> "Walang naibigay na sagot ang AI ($m). Subukan ulit."
            else -> "May problema sa AI: ${m.take(160)}"
        }
    }
}

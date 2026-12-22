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

/** What went wrong with the AI, in words the user can act on (English, like the rest of TUC). */
object LlmErrors {
    private val RETRY_CODES = setOf(408, 425, 500, 502, 503, 504, 529)

    /** The server's own passing trouble (not the network's, not the user's). */
    fun busy(e: Throwable): Boolean = e is LlmException && retryable(e)

    fun retryable(e: Throwable): Boolean {
        if (e is LlmException) {
            if (e.status in RETRY_CODES) return true
            if (e.status != 0) return false
            val m = e.message.orEmpty().lowercase()
            return "overloaded" in m || "unavailable" in m || "timeout" in m || "timed out" in m
        }
        return e is IOException
    }

    /** Why signing in failed: Google's own words when it refused the key, so the reason is not lost. */
    fun signIn(e: Throwable): String {
        val status = (e as? LlmException)?.status ?: 0
        if (status !in setOf(400, 401, 403)) return friendly(e)
        val said = e.message.orEmpty().substringAfter(": ").take(240)
        return "Google did not accept this key (error $status): $said"
    }

    /** "Try again in 40 seconds." / "It starts again at 4:00 PM." */
    private fun tryAgain(at: Long?, now: Long = System.currentTimeMillis()): String {
        val s = ((at ?: return "Wait a minute and try again.") - now) / 1000
        return when {
            s < 5 -> "Try again now."
            s < 90 -> "Try again in $s seconds."
            else -> "It starts again at " + java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(at)) + "."
        }
    }

    fun friendly(e: Throwable, model: String = ""): String {
        val m = e.message.orEmpty()
        val low = m.lowercase()
        val status = (e as? LlmException)?.status ?: 0
        return when {
            status == 429 || "resource_exhausted" in low || "quota" in low || "rate limit" in low ->
                "Gemini's free quota is used up on every model TUC can use. " + tryAgain((e as? LlmException)?.retryAt)
            status == 401 || status == 403 || "api key not valid" in low || "invalid api key" in low || "permission" in low ->
                "TUC is not signed in to its AI, or the key stopped working. In TUC6.0 ⚙ tap \"Sign in with Google\"."
            status == 404 || ("not found" in low && "model" in low) ->
                "The model${if (model.isNotBlank()) " \"$model\"" else ""} is gone or not known. In TUC6.0 ⚙ tap \"Sign in with Google\" again to get the newest Gemini, or change it under Advanced."
            status in RETRY_CODES || "overloaded" in low -> "The AI server is busy right now. Try again in a few seconds."
            e is java.net.UnknownHostException || e is java.net.ConnectException -> "No internet, or the AI server cannot be reached."
            e is java.net.SocketTimeoutException || "timed out" in low || "timeout" in low -> "The AI took too long to answer. Try again, or pick a faster model."
            "declined" in low || "blocked" in low || "safety" in low -> "The AI declined this question. Try asking it another way."
            "finishreason" in low -> "The AI gave no answer ($m). Try again."
            else -> "Something went wrong with the AI: ${m.take(160)}"
        }
    }
}

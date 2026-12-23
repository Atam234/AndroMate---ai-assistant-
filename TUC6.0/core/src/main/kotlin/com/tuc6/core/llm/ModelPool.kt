package com.tuc6.core.llm

import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** How long a used-up Gemini model must be left alone, read from Google's 429 answer. */
object Quota {
    private val RETRY_DELAY = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+(?:\\.\\d+)?)s\"")
    private val RETRY_IN = Regex("retry in (\\d+(?:\\.\\d+)?)\\s*s", RegexOption.IGNORE_CASE)
    private val NONE = Regex("limit:\\s*0(?![.\\d])")
    private const val MINUTE = 60_000L
    private const val DAY = 24 * 60 * MINUTE

    /** [text]: the message and the body of the 429. */
    fun restMs(text: String, now: Long): Long = when {
        NONE.containsMatchIn(text) -> DAY // this model is not in the free plan at all
        "PerDay" in text -> untilReset(now)
        else -> (RETRY_DELAY.find(text) ?: RETRY_IN.find(text))?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() + 1000 } ?: MINUTE
    }

    /** The daily count starts again at midnight Pacific time. */
    private fun untilReset(now: Long): Long {
        val t = Instant.ofEpochMilli(now).atZone(ZoneId.of("America/Los_Angeles"))
        return t.truncatedTo(ChronoUnit.DAYS).plusDays(1).toInstant().toEpochMilli() - now
    }
}

/**
 * What TUC has learned about the Gemini models while it runs, shared by every question: which ones
 * are used up or busy and until when (Google counts the free limit per model), and the lightest
 * thinking level each one takes.
 */
class ModelPool(private val clock: () -> Long = System::currentTimeMillis) {
    private val restUntil = ConcurrentHashMap<String, Long>()
    private val lightest = ConcurrentHashMap<String, Thinking>()

    fun resting(model: String): Boolean = (restUntil[model] ?: 0L) > clock()

    /**
     * The models to ask, best first, without the ones that are resting. When all of them rest, the
     * one that wakes first is asked anyway: the wait is only TUC's estimate, Google has the last word.
     */
    fun awake(line: List<String>): List<String> =
        line.filterNot(::resting).ifEmpty { listOfNotNull(line.minByOrNull { restUntil[it] ?: 0L }) }

    fun worked(model: String) { restUntil.remove(model) }

    fun failed(model: String, e: Throwable) {
        val status = (e as? LlmException)?.status ?: 0
        val ms = when {
            status == 429 -> Quota.restMs(e.message.orEmpty() + (e as LlmException).body, clock())
            status == 404 -> GONE_MS
            LlmErrors.busy(e) || e is java.net.SocketTimeoutException -> BUSY_MS
            else -> return
        }
        restUntil[model] = clock() + ms
    }

    /** When the first of [line] can be asked again. */
    fun wakesAt(line: List<String>): Long? = line.mapNotNull { restUntil[it] }.minOrNull()

    /** The level to ask [model] for: [wanted], or the nearest one above it that the model takes. */
    fun thinking(model: String, wanted: Thinking): Thinking = maxOf(wanted, lightest[model] ?: Thinking.MINIMAL)

    /** [model] refused [level]: next time the one after it. */
    fun refused(model: String, level: Thinking) { lightest[model] = Thinking.entries[(level.ordinal + 1).coerceAtMost(Thinking.entries.lastIndex)] }

    private companion object {
        const val BUSY_MS = 20_000L
        const val GONE_MS = 24 * 3600_000L
    }
}

/**
 * Asks Gemini's models in turn until one answers:
 *
 * - used up, busy, gone or no answer: the next model is asked at once;
 * - silent for [usualMs], or as long as the question allows: the next model is asked too, and whichever answers first wins;
 * - a bad key, no internet or a refused question: no other model would do better, so it ends there.
 */
class Relay(private val usualMs: Long = 7_000) {
    /** One model's turn is over because another one is already talking. */
    class Superseded : Exception()

    private class Done<T>(val model: String, val result: Result<T>)

    /** [talking]: an answer is already coming in, so no other model needs to be asked. */
    fun <T> run(line: List<String>, pool: ModelPool, talking: () -> Boolean = { false }, patienceMs: Long = 0, call: (String) -> T): T {
        val threads = Executors.newCachedThreadPool { r -> Thread(r, "tuc-llm").apply { isDaemon = true } }
        val done = LinkedBlockingQueue<Done<T>>()
        val queue = ArrayDeque(pool.awake(line))
        var running = 0
        var why: Throwable? = null
        fun next() {
            val m = queue.removeFirstOrNull() ?: return
            running++
            threads.execute { done.put(Done(m, runCatching { call(m) })) }
        }
        try {
            next()
            while (running > 0) {
                val d = if (queue.isEmpty()) done.take() else done.poll(if (patienceMs > 0) patienceMs else usualMs, TimeUnit.MILLISECONDS)
                if (d == null) { if (!talking()) next(); continue }
                running--
                val e = d.result.exceptionOrNull()
                if (e == null) { pool.worked(d.model); return d.result.getOrThrow() }
                if (e is Superseded) continue
                if (!anotherMayDo(e)) throw e
                pool.failed(d.model, e)
                // A busy moment passes by itself, a used-up limit does not: say the hopeful one.
                if (why == null || LlmErrors.busy(e)) why = e
                if (!talking()) next()
            }
            val e = why ?: LlmException("Gemini gave no answer.")
            throw if (e is LlmException && e.status == 429) LlmException(e.message.orEmpty(), 429, e.body, pool.wakesAt(line)) else e
        } finally {
            threads.shutdownNow()
        }
    }

    private fun anotherMayDo(e: Throwable): Boolean = when (e) {
        is LlmException -> when (e.status) {
            401, 403 -> false
            400 -> "api key" !in e.message.orEmpty().lowercase()
            0 -> e.message.orEmpty().lowercase().let { "blocked" !in it && "declined" !in it }
            else -> true
        }
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException -> false
        else -> e is IOException
    }
}

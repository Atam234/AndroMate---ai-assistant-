package com.tuc6.core.web

import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** All that the web gave on one question. The pages that were read come first in [hits], in the order of [pages]. */
data class Found(val hits: List<Hit> = emptyList(), val pages: List<Page> = emptyList(), val pics: List<Pic> = emptyList()) {
    val empty get() = hits.isEmpty() && pics.isEmpty()
    /** As numbered in the answer: `[1]` is the first. */
    val sources: List<Source> get() = hits.map { Source(it.title, it.link) }
}

/**
 * Looks something up the way answer engines (Vane, morphic) do, from the phone itself: several
 * search engines and the picture search at once, then the best few pages are opened and read, not
 * only their two-line summaries. Whatever is slow is left behind: someone is waiting.
 */
class Study(private val web: Fetch, private val now: Instant = Instant.now()) {
    /** How long each part may take at most, and how long the rest is waited for once there is enough. */
    data class Patience(val search: Long = 5_000, val pages: Long = 4_500, val grace: Long = 700)

    fun find(l: LookUp, patience: Patience = Patience(), onStage: (String) -> Unit = {}): Found {
        if (l.news) return Found(Web.find(l, web, now, patience.search + 2_000))
        val crew = Executors.newCachedThreadPool { r -> Thread(r, "tuc-web").apply { isDaemon = true } }
        try {
            val how = l.how.isNotBlank()
            val pictures = crew.submit<List<Pic>> { pictures(l) }
            // The pages Gemini knows of are opened while the engines are still being asked.
            val known = l.pages.mapNotNull(Address::safe).distinct().take(3).associateWith { u -> crew.submit<Page?> { read(l, u) } }
            val asks = buildList<() -> List<Hit>> {
                add { duck(Engines.duckUrl(l.query)).let(Engines::duck) }
                // Bing now and then answers a program with something else altogether: only what is about the question is kept.
                add { Web.feed(web.get(Engines.bingUrl(l.namesFirst)), news = false).filter { l.about("${it.title} ${it.text} ${it.link}") >= 0.5f } }
                add { Engines.mojeek(web.get(Engines.mojeekUrl(l.query))) }
                if (!how) { add { Web.wikipedia(web.get(Web.wikiUrl(l.query))) }; if (!l.pictures) add { Web.feed(web.get(Web.newsUrl(l)), news = true).sortedByDescending { it.at ?: Instant.EPOCH }.take(5) } }
            }
            val lists = gather(crew, asks, patience.search, patience.grace) { got -> got.sumOf { it.size } >= 6 }
            val ranked = rank(l, lists)
            val open = (if (l.pictures) emptyList() else ranked.filter(::readable)).map { it.link }.filter { u -> known.keys.none { Engines.key(it) == Engines.key(u) } }.take(PAGES - known.size.coerceAtMost(2))
            val all = known.keys + open
            if (all.isNotEmpty()) onStage("Reading ${all.map(Address::host).distinct().take(3).joinToString(", ")}…")
            val jobs = known.values.map { f -> { listOfNotNull(f.get()) } } + open.map { u -> { listOfNotNull(read(l, u)) } }
            val read = gather(crew, jobs, patience.pages, patience.grace) { got -> got.count { it.isNotEmpty() } >= 2 }.flatten()
            // In the order they were found, not in the order they arrived.
            val pages = all.mapNotNull { u -> read.firstOrNull { it.url == u } }.distinctBy { it.title + it.parts.size }
            val shots = runCatching { pictures.get(if (open.isEmpty()) patience.search else patience.grace, TimeUnit.MILLISECONDS) }.getOrDefault(emptyList())
            val hits = pages.map { p -> ranked.firstOrNull { Engines.key(it.link) == Engines.key(p.url) }?.copy(link = p.url) ?: Hit(p.title, Address.host(p.url), "", link = p.url) } +
                ranked.filter { h -> pages.none { Engines.key(it.url) == Engines.key(h.link) } }
            return Found(hits.take(MOST_HITS), pages, choose(l, pages, shots))
        } finally { crew.shutdownNow() }
    }

    /** Only a page that is there, and is about it: an address Gemini remembers may be gone or somebody else's by now. */
    private fun read(l: LookUp, url: String): Page? = PageReader.read(web.get(url), url)?.takeIf { p -> l.about(p.title + " " + p.parts.joinToString(" ") { it.text }) >= 0.5f }

    /** DuckDuckGo, unless it has asked for a person a short while ago. */
    private fun duck(url: String): String {
        if (System.nanoTime() < duckRestsUntil) throw java.io.IOException("DuckDuckGo wants a rest")
        return web.get(url).also { if (Engines.duckAsksForAPerson(it)) { duckRestsUntil = System.nanoTime() + REST_NS; throw java.io.IOException("DuckDuckGo asks for a person") } }
    }

    private fun pictures(l: LookUp): List<Pic> {
        val how = l.how.isNotBlank()
        val q = l.namesFirst + if (how) " screenshot" else ""
        // A picture is known by its name only: it has to say what it is about.
        fun about(p: Pic) = l.about("${p.title} ${p.page} ${p.url.substringAfterLast('/')}") >= 0.5f && !(how && EMBLEM.containsMatchIn("${p.title} ${p.url}"))
        val free = if (how) emptyList() else runCatching { Engines.commons(web.get(Engines.commonsUrl(l.query))) }.getOrDefault(emptyList()).filter(::about)
        if (free.size >= 8) return free
        val bing = runCatching { Engines.bingPictures(web.get(Engines.bingPicturesUrl(q))) }.getOrDefault(emptyList()).filter(::about)
        if (free.size + bing.size >= 3) return free + bing
        return free + bing + runCatching { Engines.duckPictures(duck(Engines.duckPicturesUrl(q, Engines.duckToken(duck(Engines.duckTokenUrl(q))) ?: return free + bing))) }.getOrDefault(emptyList()).filter(::about)
    }

    /**
     * What each of [jobs] gives, as far as it is there in time: at most [capMs] for all of them, and
     * only [graceMs] more once [enough].
     */
    private fun <T> gather(crew: java.util.concurrent.ExecutorService, jobs: List<() -> List<T>>, capMs: Long, graceMs: Long, enough: (List<List<T>>) -> Boolean): List<List<T>> {
        val done = LinkedBlockingQueue<Pair<Int, List<T>>>()
        jobs.forEachIndexed { i, j -> crew.execute { done += i to runCatching(j).getOrDefault(emptyList()) } }
        val got = sortedMapOf<Int, List<T>>()
        var until = System.nanoTime() + capMs * 1_000_000
        var graced = false
        while (got.size < jobs.size) {
            val (i, r) = done.poll((until - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS) ?: break
            got[i] = r
            if (!graced && enough(got.values.toList())) { graced = true; until = minOf(until, System.nanoTime() + graceMs * 1_000_000) }
        }
        return got.values.toList()
    }

    /** One list out of all: what several engines have, and have high up, first; the owner's own help before others'. */
    private fun rank(l: LookUp, lists: List<List<Hit>>): List<Hit> {
        val score = HashMap<String, Float>()
        val first = LinkedHashMap<String, Hit>()
        for (hits in lists) hits.forEachIndexed { i, h ->
            val k = if (h.link.isBlank()) h.title.lowercase() else Engines.key(h.link)
            score[k] = (score[k] ?: 0f) + 1f / (8 + i)
            if (first[k].let { it == null || it.text.length < h.text.length && it.at == null }) first[k] = h
        }
        val words = l.words
        fun bonus(h: Hit): Float {
            val host = Address.host(h.link)
            val owner = Address.site(host).substringBefore('.')
            var b = 0.06f * (l.about("${h.title} ${h.text} ${h.link}") - 0.5f)
            if (l.site.isNotBlank() && Address.site(Address.host("https://" + l.site.substringAfter("://"))) == Address.site(host)) b += 0.12f
            else if (owner.length > 2 && owner in words) b += 0.08f
            if (l.how.isNotBlank() && Regex("(?:^|\\.)(?:help|support|docs|learn)\\.|/(?:help|support|docs|hc)/").containsMatchIn(h.link)) b += 0.04f
            if (h.at != null && Duration.between(h.at, now).toDays() > 30) b -= 0.05f
            if (h.source == "Wikipedia") b += 0.03f
            return b
        }
        return first.entries.sortedByDescending { score.getValue(it.key) + bonus(it.value) }.map { it.value }
    }

    /** Films, posts behind a login and files hold no text to read. */
    private fun readable(h: Hit) = Address.safe(h.link) != null && Address.site(Address.host(h.link)) !in SHUT && !Regex("\\.(?:pdf|docx?|pptx?|xlsx?|zip|apk|mp4)(?:$|\\?)", RegexOption.IGNORE_CASE).containsMatchIn(h.link)

    /** The pictures the answer may use: those standing in the pages that were read, at the part that speaks about it, and the picture search's. */
    private fun choose(l: LookUp, pages: List<Page>, shots: List<Pic>): List<Pic> {
        val own = pages.flatMap { p -> p.excerpt(l.words, Writer.PAGE_LETTERS, l.how.isNotBlank()).mapNotNull { it.pic }.take(4) }.take(MOST_PICS / 2)
        val seen = mutableSetOf<String>()
        return (own + shots.filter { Address.site(Address.host(it.page)) !in STOCK }).filter { seen.add(it.url.substringBefore('?')) }.take(MOST_PICS)
    }

    companion object {
        /** For all questions: it is the phone that is known to them, not one search. */
        @Volatile internal var duckRestsUntil = Long.MIN_VALUE
        private const val REST_NS = 15 * 60 * 1_000_000_000L
        private const val PAGES = 4
        private const val MOST_HITS = 10
        private const val MOST_PICS = 12
        private val SHUT = setOf("youtube.com", "youtu.be", "tiktok.com", "facebook.com", "instagram.com", "x.com", "twitter.com", "pinterest.com", "linkedin.com", "google.com")
        /** Shows nobody how something is done. */
        private val EMBLEM = Regex("(?i)(?:^|[^a-z])(?:logos?|icons?|social-cards?|banner|wallpaper)(?![a-z])")
        /** Pictures with a watermark across them. */
        private val STOCK = setOf("shutterstock.com", "alamy.com", "istockphoto.com", "gettyimages.com", "dreamstime.com", "123rf.com", "depositphotos.com", "vecteezy.com")
    }
}

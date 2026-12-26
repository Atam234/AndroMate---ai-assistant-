package com.tuc6.core.web

import com.tuc6.core.snap.TextMatch
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** All that the web gave on one question. The pages that were read come first in [hits], in the order of [pages]. */
data class Found(val hits: List<Hit> = emptyList(), val pages: List<Page> = emptyList(), val pics: List<Pic> = emptyList()) {
    val empty get() = hits.isEmpty() && pics.isEmpty()
    /** As numbered in the answer: `[1]` is the first. */
    val sources: List<Source> get() = hits.map { Source(it.title, it.link, if (Address.host(it.link) == "news.google.com") it.source else "") }
}

/**
 * Looks something up the way answer engines (Vane, morphic) do, from the phone itself: several
 * search engines at once, the question also in other words, and the picture search beside them. The
 * websites found are opened and read while the slower engines still answer, not only their two-line
 * summaries. Up to twenty different websites and enough pictures to choose fifteen from; whatever is
 * slow is left behind: someone is waiting.
 *
 * [wordings]: thinks of other words for the question when it came with none ([LookUp.more]).
 */
class Study(private val web: Fetch, private val now: Instant = Instant.now(), private val wordings: (() -> List<String>)? = null) {
    /** How long each part may take at most, and how long the rest is waited for once there is enough. */
    data class Patience(val search: Long = 5_000, val pages: Long = 4_500, val grace: Long = 700)

    /** [onPics]: the pictures to choose from, as soon as they are known, so that they can be fetched meanwhile. */
    fun find(l: LookUp, patience: Patience = Patience(), onPics: (List<Pic>) -> Unit = {}, onStage: (String) -> Unit = {}): Found {
        val crew = Executors.newCachedThreadPool { r -> Thread(r, "tuc-web").apply { isDaemon = true } }
        try { return (if (l.news) news(l, crew, patience) else Search(l, crew, patience, onStage).find(onPics)).also { if (l.news) onPics(it.pics) } }
        finally { crew.shutdownNow() }
    }

    /** A few pictures of [l], and nothing else: for a step of a lesson that has none yet. */
    fun show(l: LookUp, patience: Patience = Patience(search = 3_500, grace = 300)): List<Pic> {
        val crew = Executors.newCachedThreadPool { r -> Thread(r, "tuc-web").apply { isDaemon = true } }
        try { return Search(l.copy(quick = true), crew, patience) {}.pictures(both = true).take(6) } finally { crew.shutdownNow() }
    }

    /** One question on its way. */
    private inner class Search(private val l: LookUp, private val crew: ExecutorService, private val patience: Patience, private val onStage: (String) -> Unit) {
        private val how = l.how.isNotBlank()
        /** Done on a website or in an app: only a picture of that screen shows it. */
        private val screen = how && !l.real
        /** Many websites are wanted, not only the first good ones. */
        private val wide = !l.quick && !l.pictures
        /** The question, and then its other wordings as they come. A page counts when it is about any of them. */
        private val asked = CopyOnWriteArrayList(listOf(l))
        private val others: Future<List<LookUp>> = crew.submit<List<LookUp>> {
            val words = l.more.ifEmpty { if (l.quick || wordings == null) emptyList() else runCatching(wordings).getOrDefault(emptyList()) }
            words.map { it.trim() }.filter { it.length in 2..120 && !LookUp.same(it, l.query) }.distinct().take(3).map { l.copy(query = it, more = emptyList()) }.also { asked += it }
        }
        private fun other(i: Int): LookUp? = runCatching { others.get(patience.search, TimeUnit.MILLISECONDS) }.getOrNull()?.getOrNull(i)
        private fun about(text: String) = asked.maxOf { it.about(text) }

        // ---- reading -------------------------------------------------------------------------------------

        private val opened = LinkedHashMap<String, String>()
        private val done = LinkedBlockingQueue<Pair<String, Page?>>()
        /** Taking a page apart is work for the phone: only a few at once. */
        private val hands = Semaphore(4)
        private val most = if (l.quick) 4 else if (how) 9 else l.mostSites

        /** Opens [url] unless it, or for a wide question that website, is open already. */
        private fun open(url: String, sure: Boolean = false) = synchronized(opened) {
            val site = Address.site(Address.host(url))
            if (opened.size >= most || Engines.key(url) in opened || wide && !sure && opened.values.count { Address.site(Address.host(it)) == site } >= (if (how) 2 else 1)) return@synchronized
            opened[Engines.key(url)] = url
            crew.execute {
                val page = runCatching { val html = web.get(url); hands.acquire(); try { PageReader.read(html, url) } finally { hands.release() } }.getOrNull()
                done += url to page
            }
        }

        /** The pages that came in time and are about it: an address may be gone, or be somebody else's by now. */
        private fun read(capMs: Long, enough: Int, onRead: (Int) -> Unit): Map<String, Page> {
            val all = synchronized(opened) { opened.size }
            val got = HashMap<String, Page>()
            var back = 0
            var until = System.nanoTime() + capMs * 1_000_000
            var graced = false
            while (back < all) {
                val (url, page) = done.poll((until - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS) ?: break
                back++
                if (page == null || about(page.title + " " + page.parts.joinToString(" ") { it.text }) < 0.5f) continue
                got[Engines.key(url)] = page
                onRead(got.size)
                if (!graced && got.size >= enough) { graced = true; until = minOf(until, System.nanoTime() + patience.grace * 1_000_000) }
            }
            return got
        }

        // ---- finding -------------------------------------------------------------------------------------

        fun find(onPics: (List<Pic>) -> Unit): Found {
            val pictures = crew.submit<List<Pic>> { pictures().also { if (it.isNotEmpty()) onPics(it.take(CHOICE)) } }
            // The pages Gemini knows of are opened while the engines are still being asked.
            val known = l.pages.mapNotNull(Address::safe).distinct().take(3).onEach { open(it, sure = true) }
            val lists = gather(crew, engines(), patience.search, patience.grace, onEach = { hits -> if (!l.pictures) hits.filter(::readable).take(if (how) 2 else if (wide) 6 else 1).forEach { open(it.link) } }) { got ->
                if (wide) sites(got.flatten()) >= l.mostSites else got.sumOf { it.size } >= 6
            }
            var ranked = rank(l, asked.flatMapTo(HashSet()) { it.words }, lists)
            // The engines were short with us: the pages on which its pictures stand are about it too.
            if (wide && sites(ranked) < l.mostSites) ranked = ranked + runCatching { pictures.get(2 * patience.grace, TimeUnit.MILLISECONDS) }.getOrDefault(emptyList())
                .filter { it.page.isNotBlank() && about(it.title + " " + it.page) > 0.6f }.map { Hit(it.title, Address.host(it.page), "", link = it.page) }
                .filter { h -> Address.site(h.source) !in SHUT && ranked.none { Address.site(Address.host(it.link)) == Address.site(h.source) } }
            if (!l.pictures) ranked.filter(::readable).take(most).forEach { open(it.link) }
            val names = synchronized(opened) { opened.values.map(Address::host).distinct() }
            if (names.isNotEmpty()) onStage(if (wide && names.size > 3) "Reading ${names.size} websites: ${names.take(3).joinToString(", ")}…" else "Reading ${names.take(3).joinToString(", ")}…")
            var told = 0
            val read = read(if (wide) patience.pages + patience.pages / 4 else patience.pages, if (l.quick) 2 else if (how) 3 else l.mostSites / 2) { n ->
                if (wide && n >= told + 3) { told = n; onStage("Websites read: $n of ${names.size}…") }
            }
            // In the order they were found, not in the order they arrived.
            val order = known + ranked.map { it.link }
            val pages = order.mapNotNull { read[Engines.key(it)] }.distinctBy { it.title + it.parts.size }
            val shots = runCatching { pictures.get(if (names.isEmpty()) patience.search else patience.grace, TimeUnit.MILLISECONDS) }.getOrDefault(emptyList())
            var hits = pages.map { p -> ranked.firstOrNull { Engines.key(it.link) == Engines.key(p.url) }?.copy(link = p.url) ?: Hit(p.title, Address.host(p.url), "", link = p.url) } +
                ranked.filter { h -> pages.none { Engines.key(it.url) == Engines.key(h.link) } }
            // Twenty websites are twenty different ones, not twenty pages of one.
            if (wide && !how) hits = (hits + spare).distinctBy(::owner)
            return Found(hits.take(l.mostSites), pages.take(l.mostSites), choose(pages, shots))
        }

        /** Papers that wrote about it: they fill the list when there is room. */
        private val spare = CopyOnWriteArrayList<Hit>()
        private fun owner(h: Hit) = if (Address.host(h.link) == "news.google.com") h.source.lowercase() else Address.site(Address.host(h.link))
        private fun sites(hits: List<Hit>) = hits.map(::owner).distinct().size

        private fun bing(q: String, of: LookUp) = Web.feed(web.get(Engines.bingUrl(q)), news = false)
            // Bing now and then answers a program with something else altogether: only what is about the question is kept.
            .filter { h -> Address.host(h.link).let { it.isNotEmpty() && it != "bing.com" } && "${h.title} ${h.text} ${h.link}".let { t -> of.about(t) >= 0.5f || about(t) >= 0.5f } }

        private fun engines() = buildList<() -> List<Hit>> {
            add { Engines.duck(duck(Engines.duckUrl(l.query))) }
            add { bing(l.namesFirst, l) }
            add { Engines.mojeek(web.get(Engines.mojeekUrl(l.query))) }
            if (!how) { add { Web.wikipedia(web.get(Web.wikiUrl(l.query))) }; if (!l.pictures) add { Web.feed(web.get(Web.newsUrl(l)), news = true).also { spare += it.take(40) }.sortedByDescending { it.at ?: Instant.EPOCH }.take(5) } }
            if (!wide) return@buildList
            // The same in other words, where there are any; else what the engines have on their next page.
            add { Engines.duck(duck(other(0)?.let { Engines.duckUrl(it.query) } ?: Engines.duckUrl(l.query, from = 10))) }
            add { Engines.mojeek(web.get(other(0)?.let { Engines.mojeekUrl(it.query) } ?: Engines.mojeekUrl(l.query, from = 10))) }
            add { Engines.yahoo(web.get(Engines.yahooUrl(l.query))) }
            add { Engines.brave(web.get(Engines.braveUrl(l.query))) }
            if (!LookUp.same(l.query, l.namesFirst)) add { bing(l.query, l) }
            repeat(3) { i -> add { other(i)?.let { bing(it.query, it) }.orEmpty() } }
        }

        // ---- pictures ------------------------------------------------------------------------------------

        /** [both]: its other wording is asked for at the same time, not only when the first gives too little. */
        fun pictures(both: Boolean = false): List<Pic> {
            // A picture is known by its name only: it has to say what it is about.
            fun fits(p: Pic) = about("${p.title} ${p.page} ${p.url.substringAfterLast('/')}") >= 0.5f && !(screen && EMBLEM.containsMatchIn("${p.title} ${p.url}")) && Address.site(Address.host(p.page)) !in STOCK
            fun words(of: LookUp) = of.namesFirst + if (screen) " screenshot" else ""
            fun bing(of: LookUp) = Engines.bingPictures(web.get(Engines.bingPicturesUrl(words(of))))
            val want = if (l.quick) 3 else if (how) 12 else CHOICE
            // The first two are collections that welcome programs; a how-to is not in them.
            fun free(of: LookUp) = if (screen) emptyList() else runCatching { Engines.commons(web.get(Engines.commonsUrl(of.query))) }.getOrDefault(emptyList()).filter(::fits)
            val got = gather(crew, listOf({ free(l).ifEmpty { other(0)?.let(::free).orEmpty() } }, { bing(l).filter(::fits) }, { if (screen) emptyList() else Engines.openverse(web.get(Engines.openverseUrl(l.query))).filter(::fits) }) + (if (both) listOf({ other(0)?.let(::bing).orEmpty().filter(::fits) }) else emptyList()), patience.search, patience.grace) { g -> g.sumOf { it.size } >= want }
            // What one place has is often all of one kind: some of each first.
            fun again(of: LookUp?) = of?.let { runCatching { bing(it) }.getOrNull() }.orEmpty().filter(::fits)
            var all = got.flatMap { it.take(CHOICE / 3) } + got.flatMap { it.drop(CHOICE / 3) }
            if (all.size < want && !both) all = all + again(other(0))
            if (all.size < minOf(want, 6)) all = all + runCatching { Engines.duckToken(duck(Engines.duckTokenUrl(words(l))))?.let { Engines.duckPictures(duck(Engines.duckPicturesUrl(words(l), it))) } }.getOrNull().orEmpty().filter(::fits)
            // Those that name all of it before those that name a part ("Philippines", asked about its beaches).
            return all.distinctBy { it.url.substringBefore('?') }.sortedByDescending { if (about("${it.title} ${it.page}") > 0.6f) 1 else 0 }
        }

        /** The pictures the answer may use: those standing in the pages that were read, at the part that speaks about it, and the picture search's. */
        private fun choose(pages: List<Page>, shots: List<Pic>): List<Pic> {
            val most = if (l.quick) 12 else CHOICE
            val words = asked.flatMapTo(HashSet()) { it.words }
            val own = pages.flatMap { p -> p.excerpt(words, Writer.PAGE_LETTERS, how).mapNotNull { it.pic }.take(if (wide && !how) 3 else 4) }.take(if (how) most * 2 / 3 else maxOf(most / 3, most - shots.size))
            val seen = mutableSetOf<String>()
            return (own + shots).filter { seen.add(it.url.substringBefore('?')) }.take(most)
        }
    }

    /** DuckDuckGo, unless it has asked for a person a short while ago. */
    private fun duck(url: String): String {
        if (System.nanoTime() < duckRestsUntil) throw java.io.IOException("DuckDuckGo wants a rest")
        return web.get(url).also { if (Engines.duckAsksForAPerson(it)) { duckRestsUntil = System.nanoTime() + REST_NS; throw java.io.IOException("DuckDuckGo asks for a person") } }
    }

    /** Newest first, none of it stale, no paper more than twice; with the pictures the papers gave it. The pages are not opened: the headlines are the news. */
    private fun news(l: LookUp, crew: ExecutorService, patience: Patience): Found {
        fun fresh(h: Hit) = h.at == null || Duration.between(h.at, now).toDays() <= 14
        val q = l.query.ifBlank { "Philippines" }
        val got = gather(crew, listOf<() -> List<Pair<Hit, Pic?>>>(
            { Web.feed(web.get(Web.newsUrl(l)), news = true).map { it to null } },
            { Engines.duckToken(duck(Engines.duckTokenUrl(q)))?.let { t -> Engines.duckNews(duck(Engines.duckNewsUrl(q, t))) }.orEmpty().filter { (h, _) -> l.query.isBlank() || l.about("${h.title} ${h.text}") >= 0.5f } },
        ), patience.search + 2_000, patience.grace * 2) { g -> g.flatten().distinctBy { it.first.source }.size >= l.mostSites }
        val papers = HashMap<String, Int>()
        val all = got.flatten().filter { fresh(it.first) }
            .groupBy { TextMatch.normalize(it.first.title) }.values.map { same -> same.firstOrNull { it.second != null } ?: same.first() }
            .sortedByDescending { it.first.at ?: Instant.EPOCH }
            .filter { (h, _) -> papers.merge(h.source.lowercase(), 1, Int::plus)!! <= 2 }.take(l.mostSites)
        return Found(all.map { it.first }, pics = all.mapNotNull { it.second }.distinctBy { it.url }.take(l.mostShots))
    }

    /**
     * What each of [jobs] gives, as far as it is there in time: at most [capMs] for all of them, and
     * only [graceMs] more once [enough]. [onEach] gets each one's as it comes.
     */
    private fun <T> gather(crew: ExecutorService, jobs: List<() -> List<T>>, capMs: Long, graceMs: Long, onEach: (List<T>) -> Unit = {}, enough: (List<List<T>>) -> Boolean): List<List<T>> {
        val done = LinkedBlockingQueue<Pair<Int, List<T>>>()
        jobs.forEachIndexed { i, j -> crew.execute { done += i to runCatching(j).getOrDefault(emptyList()) } }
        val got = sortedMapOf<Int, List<T>>()
        var until = System.nanoTime() + capMs * 1_000_000
        var graced = false
        while (got.size < jobs.size) {
            val (i, r) = done.poll((until - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS) ?: break
            got[i] = r
            onEach(r)
            if (!graced && enough(got.values.toList())) { graced = true; until = minOf(until, System.nanoTime() + graceMs * 1_000_000) }
        }
        return got.values.toList()
    }

    /** One list out of all: what several engines have, and have high up, first; the owner's own help before others'. */
    private fun rank(l: LookUp, words: Set<String>, lists: List<List<Hit>>): List<Hit> {
        val score = HashMap<String, Float>()
        val first = LinkedHashMap<String, Hit>()
        for (hits in lists) hits.forEachIndexed { i, h ->
            val k = if (h.link.isBlank()) h.title.lowercase() else Engines.key(h.link)
            score[k] = (score[k] ?: 0f) + 1f / (8 + i)
            if (first[k].let { it == null || it.text.length < h.text.length && it.at == null }) first[k] = h
        }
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

    companion object {
        /** For all questions: it is the phone that is known to them, not one search. */
        @Volatile internal var duckRestsUntil = Long.MIN_VALUE
        private const val REST_NS = 15 * 60 * 1_000_000_000L
        /** So many pictures are looked at: some of them show something else. */
        private const val CHOICE = 24
        private val SHUT = setOf("youtube.com", "youtu.be", "tiktok.com", "facebook.com", "instagram.com", "x.com", "twitter.com", "pinterest.com", "linkedin.com", "google.com")
        /** Shows nobody how something is done. */
        private val EMBLEM = Regex("(?i)(?:^|[^a-z])(?:logos?|icons?|social-cards?|banner|wallpaper)(?![a-z])")
        /** Pictures with a watermark across them. */
        private val STOCK = setOf("shutterstock.com", "alamy.com", "istockphoto.com", "gettyimages.com", "dreamstime.com", "123rf.com", "depositphotos.com", "vecteezy.com")
    }
}

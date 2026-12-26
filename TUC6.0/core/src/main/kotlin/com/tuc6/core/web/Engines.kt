package com.tuc6.core.web

import com.tuc6.core.llm.JsonTools
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Search engines that answer a phone without a key: how each is asked and how its answer is read,
 * learned from ddgs (DuckDuckGo, Bing, Mojeek, Yahoo, Brave) and bing-image-search-mcp. Any of them may be away or
 * have changed its page; [Study] asks several at once and lives without the rest.
 */
object Engines {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** [from]: the results after so many (the second page: 10). */
    fun duckUrl(q: String, from: Int = 0) = "https://html.duckduckgo.com/html/?kl=wt-wt&q=" + enc(q) + if (from > 0) "&s=$from&dc=${from + 1}" else ""
    /** Always ten, whatever count is asked for: more come only from asking in other words. */
    fun bingUrl(q: String) = "https://www.bing.com/search?format=rss&count=10&q=" + enc(q)
    fun mojeekUrl(q: String, from: Int = 0) = "https://www.mojeek.com/search?q=" + enc(q) + if (from > 0) "&s=${from + 1}" else ""
    fun yahooUrl(q: String) = "https://search.yahoo.com/search?p=" + enc(q)
    fun braveUrl(q: String) = "https://search.brave.com/search?source=web&q=" + enc(q)
    /** Pictures fit for everyone (strict). */
    fun bingPicturesUrl(q: String) = "https://www.bing.com/images/async?async=1&first=1&count=35&adlt=strict&q=" + enc(q)
    fun duckTokenUrl(q: String) = "https://duckduckgo.com/?iax=images&ia=images&q=" + enc(q)
    fun duckNewsUrl(q: String, token: String) = "https://duckduckgo.com/news.js?l=wt-wt&o=json&noamp=1&p=1&q=" + enc(q) + "&vqd=" + enc(token)
    fun duckPicturesUrl(q: String, token: String) = "https://duckduckgo.com/i.js?o=json&l=wt-wt&p=1&q=" + enc(q) + "&vqd=" + enc(token)

    /** Wikimedia's own picture collection, asked in the way meant for programs. */
    fun commonsUrl(q: String) = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=30&prop=imageinfo&iiprop=url%7Csize%7Cmime&iiurlwidth=960&gsrsearch=" + enc("$q filetype:bitmap")

    /** Openverse: pictures under a free licence out of many collections, also meant for programs. */
    fun openverseUrl(q: String) = "https://api.openverse.org/v1/images/?page_size=20&mature=false&q=" + enc(q)

    fun openverse(json: String): List<Pic> = ((JsonTools.json.parseToJsonElement(json) as? JsonObject)?.get("results") as? JsonArray).orEmpty().mapNotNull { r ->
        val o = r as? JsonObject ?: return@mapNotNull null
        fun n(k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: 0
        pic(str(o, "url"), str(o, "thumbnail"), str(o, "foreign_landing_url"), str(o, "title"), n("width"), n("height"))
    }

    fun commons(json: String): List<Pic> {
        val pages = ((JsonTools.json.parseToJsonElement(json) as? JsonObject)?.get("query") as? JsonObject)?.get("pages") as? JsonObject ?: return emptyList()
        return pages.values.mapNotNull { it as? JsonObject }.sortedBy { (it["index"] as? JsonPrimitive)?.intOrNull ?: 99 }.mapNotNull { p ->
            val i = (p["imageinfo"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@mapNotNull null
            fun n(k: String) = (i[k] as? JsonPrimitive)?.intOrNull ?: 0
            val name = str(p, "title").substringAfter(':').substringBeforeLast('.').replace('_', ' ')
            pic(str(i, "thumburl").ifBlank { str(i, "url") }, str(i, "thumburl"), str(i, "descriptionurl"), name, n("thumbwidth"), n("thumbheight"))
        }
    }

    /** DuckDuckGo wants a person to answer a puzzle: it is left alone then, not got around. */
    fun duckAsksForAPerson(html: String) = "anomaly" in html || "bots use DuckDuckGo" in html

    fun duck(html: String): List<Hit> = Jsoup.parse(html).select("a.result__a").mapNotNull { a ->
        val at = unwrap(a.attr("href")) ?: return@mapNotNull null
        val box = a.parents().firstOrNull { it.hasClass("result__body") || it.hasClass("result") }
        if (box?.parents()?.plus(box)?.any { it.hasClass("result--ad") } == true) return@mapNotNull null
        Hit(a.text().trim(), Address.host(at), box?.selectFirst(".result__snippet")?.text().orEmpty().take(400), link = at)
    }

    /** DuckDuckGo's links go through its own "/l/?uddg="; its adverts through "/y.js". */
    private fun unwrap(href: String): String? {
        val wrapped = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() } ?: href
        return Address.safe(wrapped)?.takeIf { Address.site(Address.host(it)) != "duckduckgo.com" }
    }

    fun mojeek(html: String): List<Hit> = Jsoup.parse(html).select("ul[class*=results] > li").mapNotNull { li ->
        val a = li.selectFirst("h2 a") ?: return@mapNotNull null
        val at = Address.safe(a.attr("href")) ?: return@mapNotNull null
        Hit(a.text().trim(), Address.host(at), li.selectFirst("p.s")?.text().orEmpty().take(400), link = at)
    }

    /** Yahoo's links go through its own ".../RU=(the address)/RK=...". */
    fun yahoo(html: String): List<Hit> = Jsoup.parse(html).select("div[class*=relsrch]").mapNotNull { r ->
        val a = r.selectFirst("div[class*=Title] a[href]") ?: return@mapNotNull null
        val at = Address.safe(Regex("/RU=([^/]+)/").find(a.attr("href"))?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() } ?: a.attr("href")) ?: return@mapNotNull null
        val title = (r.selectFirst("div[class*=Title] h3") ?: a).text().trim()
        Hit(title, Address.host(at), r.selectFirst("div[class*=Text]")?.text().orEmpty().take(400), link = at).takeIf { title.isNotEmpty() && Address.site(it.source) !in setOf("yahoo.com", "bing.com") }
    }

    fun brave(html: String): List<Hit> = Jsoup.parse(html).select("div[data-type=web]").mapNotNull { r ->
        val a = r.select("a[href]").firstOrNull { it.selectFirst("div[class*=title]") != null } ?: return@mapNotNull null
        val at = Address.safe(a.attr("href")) ?: return@mapNotNull null
        Hit(a.select("div[class*=title]").last()!!.text().trim(), Address.host(at), r.selectFirst("div[class*=snippet] div[class*=content]")?.text().orEmpty().take(400), link = at)
    }

    /** Every result of Bing's pictures carries its facts as JSON in the attribute "m". */
    fun bingPictures(html: String): List<Pic> = Jsoup.parse(html).select("a.iusc[m]").mapNotNull { a ->
        val m = runCatching { JsonTools.json.parseToJsonElement(a.attr("m")) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        val size = Regex("(\\d{2,5})\\s*[x×]\\s*(\\d{2,5})").find(a.parent()?.parent()?.text().orEmpty())
        pic(str(m, "murl"), str(m, "turl"), str(m, "purl"), str(m, "t"), size?.groupValues?.get(1)?.toInt() ?: 0, size?.groupValues?.get(2)?.toInt() ?: 0)
    }

    /** The token DuckDuckGo wants back with every question for pictures. */
    fun duckToken(html: String): String? = Regex("vqd=(?:\"([^\"]+)\"|'([^']+)'|([\\d-]+)&?)").find(html)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

    fun duckPictures(json: String): List<Pic> = ((JsonTools.json.parseToJsonElement(json) as? JsonObject)?.get("results") as? JsonArray).orEmpty().mapNotNull { r ->
        val o = r as? JsonObject ?: return@mapNotNull null
        fun n(k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: 0
        pic(str(o, "image"), str(o, "thumbnail"), str(o, "url"), str(o, "title"), n("width"), n("height"))
    }

    /** The news, most of it with the picture its paper gave it. */
    fun duckNews(json: String): List<Pair<Hit, Pic?>> = ((JsonTools.json.parseToJsonElement(json) as? JsonObject)?.get("results") as? JsonArray).orEmpty().mapNotNull { r ->
        val o = r as? JsonObject ?: return@mapNotNull null
        val at = Address.safe(str(o, "url")) ?: return@mapNotNull null
        fun words(k: String) = Jsoup.parse(str(o, k)).text().trim()
        val title = words("title").ifBlank { return@mapNotNull null }
        val time = (o["date"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let(java.time.Instant::ofEpochSecond)
        Hit(title, words("source").ifBlank { Address.host(at) }, words("excerpt").take(400), time, at) to pic(str(o, "image"), str(o, "image"), at, title, 0, 0)
    }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun pic(url: String, thumb: String, page: String, title: String, w: Int, h: Int): Pic? {
        val at = Address.safe(url) ?: return null
        if (Regex("\\.(?:svg|gif)(?:$|\\?)", RegexOption.IGNORE_CASE).containsMatchIn(at) || w in 1..199 || h in 1..119) return null
        // Bing marks the searched words with letters of its own.
        return Pic(at, Address.safe(thumb).orEmpty(), Address.safe(page).orEmpty(), title.replace(Regex("[\\ue000-\\uf8ff]"), "").trim().take(140), w = w, h = h)
    }

    /** Two addresses of one page are one page. */
    internal fun key(url: String): String = Address.host(url).removePrefix("m.") + runCatching { URI(url).path }.getOrNull().orEmpty().trimEnd('/').lowercase()
}

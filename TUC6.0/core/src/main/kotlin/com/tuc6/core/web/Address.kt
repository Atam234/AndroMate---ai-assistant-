package com.tuc6.core.web

import com.tuc6.core.model.UiElement
import java.net.URI

/** Addresses of websites: which may be opened and read, whose they are, and how people say them. */
object Address {
    private const val LABEL = "[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"
    private val HOST = Regex("(?:$LABEL\\.)+[a-z][a-z0-9-]*[a-z0-9]")
    private val SHOWN = Regex("(?:https?://)?((?:$LABEL\\.)+[a-z][a-z0-9-]*[a-z0-9])(/[^\\s?#]*)?(?:[?#]\\S*)?", RegexOption.IGNORE_CASE)
    private val HOME_ONLY = Regex(".*\\.(?:local|localhost|internal|lan|home|test|invalid)")
    private val ENDINGS = setOf(
        "com", "org", "net", "gov", "edu", "io", "ai", "app", "dev", "info", "biz", "xyz", "shop", "store", "online", "site", "web", "cloud", "tech", "live", "news", "blog", "link", "page", "asia", "club", "space", "website", "tv", "me", "co", "ph",
    )
    /** "gov.ph", "co.uk": the owner's name comes before these two. */
    private val SECOND = setOf("com", "gov", "edu", "org", "net", "co", "ac", "mil", "or", "ne")

    /** "docs.github.com" of an address, without "www."; "" when it has none. */
    fun host(url: String): String = runCatching { URI(url.trim().replace(" ", "%20")).host }.getOrNull().orEmpty().lowercase().removePrefix("www.")

    /** Whose site it is: "github.com" of docs.github.com, "sss.gov.ph" of member.sss.gov.ph. */
    fun site(host: String): String {
        val p = host.split('.')
        return p.takeLast(if (p.size > 2 && p.last().length == 2 && p[p.size - 2] in SECOND) 3 else 2).joinToString(".")
    }

    /** [url] as an https address of the public web, or null: not a file, a number, something at home or one with a name and password in it. */
    fun safe(url: String): String? {
        val t = url.trim().replace(" ", "%20").let { if (it.startsWith("//")) "https:$it" else it }
        val u = runCatching { URI(t) }.getOrNull() ?: return null
        if (u.scheme?.lowercase() !in setOf("http", "https") || u.userInfo != null || u.port !in setOf(-1, 80, 443)) return null
        val h = u.host?.lowercase() ?: return null
        if (!HOST.matches(h) || HOME_ONLY.matches(h)) return null
        return "https://$h" + t.substringAfter("://").dropWhile { it != '/' && it != '?' && it != '#' }.let { if (it.startsWith("/")) it else "/$it" }
    }

    /** "github dot com", "www.sss.gov.ph/login": the website named by [words], or null when they name none. */
    fun said(words: String): String? {
        val t = words.lowercase().trim().trimEnd('.', '!', '?').replace(Regex("\\s+(?:dot|tuldok|punto)\\s+"), ".").replace(Regex("\\s*/\\s*"), "/")
        val m = SHOWN.matchEntire(t) ?: return null
        val end = m.groupValues[1].substringAfterLast('.')
        if (end !in ENDINGS && end.length != 2) return null
        return safe("https://" + m.groupValues[1] + m.groupValues[2])
    }

    /**
     * The address a browser shows, without what comes after "?" (it may hold private things); "" when
     * there is none. Address bars are at the top or the bottom of the screen.
     */
    fun shown(elements: List<UiElement>, screenHeight: Int): String = elements.asSequence()
        .filter { it.kind == UiElement.Kind.NODE && !it.password && (it.bounds.bottom < screenHeight * 0.2f || it.bounds.y > screenHeight * 0.8f) }
        .mapNotNull { SHOWN.matchEntire(it.text.trim().substringBefore(". ").trim()) }
        .firstOrNull { it.groupValues[1].substringAfterLast('.').lowercase().let { e -> e in ENDINGS || e.length == 2 } }
        ?.let { it.groupValues[1].lowercase().removePrefix("www.") + it.groupValues[2].trimEnd('/') }.orEmpty()
}

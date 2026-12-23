package com.tuc6.core

import com.tuc6.core.web.Fetch
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Web
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebTest {
    private val now = Instant.parse("2026-12-23T04:00:00Z")
    private val news = """<?xml version="1.0"?><rss><channel><title>"AI" - Google News</title>
        <item><title>New AI law passed &amp; signed - Rappler</title><link>https://news.google.com/rss/articles/abc</link><pubDate>Wed, 23 Dec 2026 01:00:00 GMT</pubDate><description>&lt;a href="x"&gt;New AI law&lt;/a&gt;</description><source url="https://www.rappler.com">Rappler</source></item>
        <item><title>Old story - Inquirer</title><link>https://news.google.com/rss/articles/def</link><pubDate>Mon, 02 Nov 2026 01:00:00 GMT</pubDate><source url="https://inquirer.net">Inquirer</source></item>
        <item><title><![CDATA[Chips & schools - GMA News]]></title><link>https://news.google.com/rss/articles/ghi</link><pubDate>Mon, 21 Dec 2026 04:00:00 GMT</pubDate><source url="https://gmanetwork.com">GMA News</source></item></channel></rss>"""
    private val pages = """<rss><channel><item><title>Black hole facts</title><link>https://www.nasa.gov/black-holes</link><description>A black hole is a place in space.</description><pubDate>Tue, 01 Dec 2026 04:00:00 GMT</pubDate></item></channel></rss>"""
    private val wiki = """{"query":{"pages":{"7":{"index":2,"title":"Event horizon","extract":"A boundary."},"4":{"index":1,"title":"Black hole","extract":"A region of spacetime."}}}}"""

    @Test fun theNewsNewestFirstAndNotStale() {
        val asked = CopyOnWriteArrayList<String>()
        val hits = Web.find(LookUp("AI", news = true), { asked += it; news }, now)
        assertEquals(listOf("New AI law passed & signed" to "Rappler", "Chips & schools" to "GMA News"), hits.map { it.title to it.source })
        assertTrue(asked.single().startsWith("https://news.google.com/rss/search?q=AI+when%3A7d&"), "$asked")
        val told = Web.results("ano ang balita sa AI", LookUp("AI", true), hits, now)
        assertTrue("1. New AI law passed & signed (Rappler, 3 h ago)" in told && "2. Chips & schools (GMA News, 2 d ago)" in told, told)
        assertEquals("- New AI law passed & signed (Rappler, 3 h ago)", Web.list(hits, now).lines().first())
        Web.find(LookUp("", news = true), { asked += it; news }, now)
        assertTrue(asked.last().startsWith("https://news.google.com/rss?"))
    }

    @Test fun researchAsksSeveralPlacesAndLivesWithoutOne() {
        val web = Fetch { u -> when { "wikipedia" in u -> wiki; "bing" in u -> pages; else -> throw java.io.IOException("no") } }
        assertEquals(listOf("Black hole", "Event horizon", "Black hole facts"), Web.find(LookUp("black holes"), web, now).map { it.title })
        assertEquals("nasa.gov", Web.find(LookUp("black holes"), web, now).last().source)
        assertTrue(Web.find(LookUp("x"), { throw java.io.IOException("offline") }, now).isEmpty())
        // One that hangs does not hold up the others.
        val from = System.nanoTime()
        val some = Web.find(LookUp("black holes"), { u -> if ("bing" in u) { Thread.sleep(5_000); pages } else if ("wiki" in u) wiki else news }, now, waitMs = 400)
        assertTrue(some.any { it.source == "Wikipedia" } && some.any { it.source == "Rappler" } && (System.nanoTime() - from) / 1e9 < 2, "$some")
    }

    @Test fun thePageForTheRest() {
        assertEquals("https://www.google.com/search?q=balitang+AI&tbm=nws", Web.googlePage(LookUp("balitang AI", true)))
        assertTrue("never orders to you" in Web.system("Tagalog") && "in Tagalog" in Web.system("Tagalog"))
    }
}

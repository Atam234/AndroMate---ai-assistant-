package com.tuc6.core

import com.tuc6.core.web.Fetch
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Study
import com.tuc6.core.web.Web
import com.tuc6.core.web.Writer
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

    private val duckNews = """{"results":[{"date":1798000000,"excerpt":"The law &amp; <b>more</b>.","image":"https://img.example.org/law.jpg","source":"Inquirer","title":"AI bill becomes law","url":"https://inquirer.net/ai-law"},
        {"date":1798000100,"image":"https://img.example.org/other.jpg","source":"Rappler","title":"New AI law passed & signed","url":"https://rappler.com/ai-law"},
        {"date":1798000200,"source":"Pets Daily","title":"A cat on a boat","url":"https://pets.example.org/cat"}]}"""

    @Test fun theNewsNewestFirstAndNotStale() {
        val asked = CopyOnWriteArrayList<String>()
        val f = Study({ asked += it; if ("news.google" in it) news else throw java.io.IOException("away") }, now).find(LookUp("AI", news = true))
        assertEquals(listOf("New AI law passed & signed" to "Rappler", "Chips & schools" to "GMA News"), f.hits.map { it.title to it.source })
        assertTrue(asked.any { it.startsWith("https://news.google.com/rss/search?q=AI+when%3A7d&") }, "$asked")
        assertEquals(listOf("Rappler", "GMA News"), f.sources.map { it.by }, "the paper, not Google")
        val told = Writer.user("ano ang balita sa AI", LookUp("AI", true), f, emptyList(), now)
        assertTrue("[1] New AI law passed & signed (Rappler, 3 h ago)" in told && "[2] Chips & schools (GMA News, 2 d ago)" in told, told)
        assertEquals("- New AI law passed & signed (Rappler, 3 h ago)", Web.list(f.hits, now).lines().first())
        asked.clear()
        Study({ asked += it; news }, now).find(LookUp("", news = true))
        assertTrue(asked.any { it.startsWith("https://news.google.com/rss?") }, "$asked")
    }

    @Test fun theNewsWithThePicturesOfThePapers() {
        val web = Fetch { u -> when { "news.google" in u -> news; "news.js" in u -> duckNews; "duckduckgo.com/?" in u -> "vqd=\"4-12\""; else -> throw java.io.IOException("no") } }
        val l = LookUp("AI", news = true)
        val f = Study(web, now).find(l)
        // One story once, with its picture and its own address; nothing about cats; newest first.
        assertEquals(setOf("New AI law passed & signed", "AI bill becomes law", "Chips & schools"), f.hits.map { it.title }.toSet())
        assertEquals(1, f.hits.count { it.source == "Rappler" })
        assertEquals("The law & more.", f.hits.single { it.source == "Inquirer" }.text)
        assertEquals(setOf("https://img.example.org/law.jpg", "https://img.example.org/other.jpg"), f.pics.map { it.url }.toSet())
        val told = Writer.user("balita sa AI", l, f, f.pics, now)
        val n = f.hits.indexOfFirst { it.source == "Inquirer" } + 1
        assertTrue("AI bill becomes law (inquirer.net), belongs to [$n]" in told, told)
        assertTrue("[[pic 4]]" in Writer.system(l, "Tagalog", 2) && "[[pic" !in Writer.system(l, "Tagalog", 0))
    }

    @Test fun researchAsksSeveralPlacesAndLivesWithoutOne() {
        val web = Fetch { u -> when { "wikipedia" in u -> wiki; "bing.com/search" in u -> pages; else -> throw java.io.IOException("no") } }
        val all = Study(web, now).find(LookUp("black holes")).hits
        assertEquals(setOf("Black hole", "Black hole facts"), all.map { it.title }.toSet(), "each website once")
        assertEquals("nasa.gov", all.single { it.title == "Black hole facts" }.source)
        assertTrue(Study({ throw java.io.IOException("offline") }, now).find(LookUp("x", news = true)).empty)
        // News that hang are not waited for.
        val from = System.nanoTime()
        assertTrue(Study({ Thread.sleep(6_000); news }, now).find(LookUp("AI", news = true), Study.Patience(search = -1_600)).empty && (System.nanoTime() - from) / 1e9 < 2)
    }

    @Test fun thePageForTheRest() {
        assertEquals("https://www.google.com/search?q=balitang+AI&tbm=nws", Web.googlePage(LookUp("balitang AI", true)))
        for (l in listOf(LookUp("AI", news = true), LookUp("AI"), LookUp("AI", quick = true), LookUp("AI", pictures = true))) assertTrue("never orders to you" in Writer.system(l, "Tagalog", 3) && "n Tagalog" in Writer.system(l, "Tagalog", 3), "$l")
    }
}

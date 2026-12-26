package com.tuc6.core

import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Study
import com.tuc6.core.web.UrlFetch
import com.tuc6.core.web.Writer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The search engines and websites as they really are today. Only on request, since they change and
 * may be out of reach: `TUC_REAL_WEB=1 ./gradlew -p core test --tests '*RealWebTest*'`. What was
 * found is written to TUC_REAL_WEB_OUT, when that is given.
 */
class RealWebTest {
    private val questions = listOf(
        LookUp("how to create a GitHub account", how = "gumawa ng GitHub account", site = "github.com", pages = listOf("https://docs.github.com/en/get-started/start-your-journey/creating-an-account-on-github")),
        LookUp("how to reset forgotten Google account password", how = "palitan ang nakalimutang password sa Google", site = "google.com", pages = listOf("https://support.google.com/accounts/answer/41078", "https://support.google.com/accounts/answer/7682439")),
        LookUp("Mayon Volcano", pictures = true),
        LookUp("what is the tallest mountain in the Philippines", quick = true),
        LookUp("solar panel price Philippines"),
        LookUp("pinakamagandang beach sa Pilipinas", more = listOf("best beaches in the Philippines", "most beautiful beach Philippines travel guide", "magandang beach Pilipinas")),
        LookUp("artificial intelligence", news = true),
    )

    @Test fun whatTheWebGives() {
        if (System.getenv("TUC_REAL_WEB") != "1") { println("skipped: set TUC_REAL_WEB=1 to ask the real web"); return }
        val out = StringBuilder()
        var found = 0
        for (l in questions) {
            val stages = mutableListOf<String>()
            val t = System.nanoTime()
            val f = Study(UrlFetch()).find(l) { stages += it }
            out.append("\n######## ${l.query}: ${(System.nanoTime() - t) / 1_000_000} ms, ${f.hits.size} hits, ${f.pages.size} pages, ${f.pics.size} pictures, ${f.hits.map { com.tuc6.core.web.Address.site(com.tuc6.core.web.Address.host(it.link)) }.distinct().size} websites; $stages\n")
            f.hits.forEach { out.append("hit  ${it.link}  |  ${it.title}\n") }
            f.pics.forEach { out.append("pic  ${it.url}\n     thumb ${it.thumb}\n     ${it.title} | near: ${it.near.take(90)} | ${it.w}x${it.h} | ${it.page}\n") }
            out.append(Writer.user("test", l, f, f.pics)).append('\n')
            if (!f.empty) found++
        }
        System.getenv("TUC_REAL_WEB_OUT")?.let { File(it).writeText(out.toString()) } ?: println(out)
        assertTrue(found > 0, "nothing at all was found")
    }

    /** One picture for one step of a lesson: what there is for it, and whether it can be had. */
    @Test fun picturesForSteps() {
        if (System.getenv("TUC_REAL_WEB") != "1") { println("skipped: set TUC_REAL_WEB=1 to ask the real web"); return }
        val out = StringBuilder()
        val steps = listOf(
            LookUp("tie a necktie", how = "magtali ng necktie", real = true, more = listOf("necktie wide end crossing over")),
            LookUp("solar inverter", explain = true, more = listOf("solar panel inverter diagram")),
            LookUp("heart chambers diagram", explain = true, more = listOf("human heart four chambers labeled")),
            LookUp("GitHub sign up page", how = "gumawa ng GitHub account"),
        )
        for (l in steps) {
            val t = System.currentTimeMillis()
            val pics = Study(UrlFetch()).show(l)
            out.append("== ${l.query} (${System.currentTimeMillis() - t} ms)\n")
            for (p in pics) out.append("  ${p.title.take(70)} | ${p.w}x${p.h} | ${p.url.take(90)} | ${runCatching { UrlFetch().bytes(p.thumb.ifBlank { p.url }).size }.getOrElse { "no: ${it.message?.take(60)}" }}\n")
        }
        System.getenv("TUC_REAL_WEB_OUT")?.let { File("$it.steps").writeText(out.toString()) } ?: println(out)
    }
}

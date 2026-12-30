package com.tuc6.core

import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.KnownOrders
import com.tuc6.core.hear.Sound
import com.tuc6.core.hear.TwoEars
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test

/** What TUC would do with what the on-phone ears wrote: only with ORDERS_HEARD, the file tools/kws-eval/orders.py makes. */
class OrdersHeardTest {
    private val names = Hearing.Names(apps = listOf("Facebook", "YouTube", "Google", "GCash", "Play Store", "Camera", "Messenger", "Loklok", "Settings", "Shopee", "TikTok", "Chrome", "Photos", "Clock", "Maps", "Gmail"), people = listOf("Nanay", "Mama", "Dave"))

    /** Without internet, so by the phone's own ears alone: with one of them, as up to 7.11.0, and with both and [KnownOrders]. */
    @Test fun whatTucWouldDo() {
        val f = System.getenv("ORDERS_HEARD") ?: return
        val rows = Json.parseToJsonElement(File(f).readText()).jsonArray.map { r -> r.jsonObject.mapValues { it.value.jsonPrimitive.content } }
        val sum = LinkedHashMap<String, IntArray>()
        for ((k, of) in rows.groupBy { it["lang"] + " " + it["kind"] }) for (now in listOf(false, true)) {
            val how = if ("whisper" in k) Sound.How.WHISPER else Sound.How.VOICE
            var right = 0; val wrong = ArrayList<String>()
            for (r in of) {
                val v = TwoEars.judge(
                    "", latin(r["omni"]!!), how, clear = { QuickCommand.parse(Hearing.repair(it, names, how)) != null }, sound = { !Hearing.doubtful(it, names) && !Hearing.unsure(it, names, how) },
                    quick = if (now) r["fast"] else "", known = { if (now) KnownOrders.nearest(it, names, how)?.takeIf { g -> g.sure }?.text else null },
                ) as? TwoEars.Verdict.Go ?: continue
                val got = Hearing.repair(v.said, names, how)
                if (r["lang"] != "talk" && (QuickCommand.parse(got) ?: got) == (QuickCommand.parse(r["said"]!!) ?: r["said"])) right++ else wrong += "${r["said"]} -> $got (${v.by})"
            }
            println("ORDER ${k.padEnd(19)} ${if (now) "now   " else "before"} right $right, wrong ${wrong.size}, of ${of.size}  ${wrong.take(8).joinToString("; ")}")
            sum.getOrPut((if (r0(of) == "talk") "talk " else "orders ") + if (now) "now" else "before") { IntArray(3) }.let { it[0] += right; it[1] += wrong.size; it[2] += of.size }
        }
        for ((k, n) in sum) println("ORDER $k: right ${n[0]}, wrong ${n[1]}, of ${n[2]}")
    }
    private fun r0(of: List<Map<String, String>>) = of.first()["lang"]
    /** As PhoneEar.tidy does: other scripts are a mishearing. */
    private fun latin(t: String) = if (t.count { it in 'a'..'z' || it in 'A'..'Z' } < t.count { it.isLetter() } * 0.8f) "" else t

    @Test fun theNearestKnownOrder() {
        val f = System.getenv("ORDERS_HEARD") ?: return
        val rows = Json.parseToJsonElement(File(f).readText()).jsonArray.map { r -> r.jsonObject.mapValues { it.value.jsonPrimitive.content } }
        for (ears in listOf(listOf("omni"), listOf("fast"), listOf("omni", "fast"))) for ((k, of) in rows.groupBy { it["lang"] + " " + it["kind"] }) {
            var right = 0; val wrong = ArrayList<String>()
            for (r in of) {
                val g = KnownOrders.nearest(ears.map { r[it]!! }, names, if ("whisper" in k) Sound.How.WHISPER else Sound.How.VOICE) ?: continue
                if (!g.sure) continue
                if (r["lang"] != "talk" && QuickCommand.parse(r["said"]!!) == QuickCommand.parse(g.text)) right++ else wrong += "${r["said"]} -> ${g.text} ${"%.2f %.2f".format(g.score, g.lead)} (${ears.joinToString(" / ") { r[it]!! }})"
            }
            println("NEAR ${k.padEnd(19)} ${ears.joinToString(" + ").padEnd(11)} right $right, wrong ${wrong.size}, of ${of.size}  ${if (ears.size == 2) wrong.joinToString("; ") else ""}")
        }
    }
}

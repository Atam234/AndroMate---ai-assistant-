package com.tuc6.core

import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.NoiseFloor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import kotlin.test.Test
import java.io.File

/** When an order is noticed, and when it is over, on recordings: only with QUIET_SCENES, the folder tools/kws-eval/quiet.py fills. */
class QuietScenesTest {
    private fun wav(f: File): ShortArray { val b = f.readBytes(); return ShortArray((b.size - 44) / 2) { ((b[44 + 2 * it].toInt() and 0xff) or (b[45 + 2 * it].toInt() shl 8)).toShort() } }

    @Test fun whenItStartsAndEnds() {
        val dir = System.getenv("QUIET_SCENES") ?: return
        val rows = Json.parseToJsonElement(File(dir, "meta.json").readText()).jsonArray.map { it.jsonObject }
        for ((kind, of) in rows.groupBy { it["kind"]!!.jsonArray.joinToString(" ") { k -> k.jsonPrimitive.content } }) {
            var noticed = 0; var maybe = 0; var cut = 0; var open = 0; val lag = ArrayList<Float>(); val late = ArrayList<Float>()
            for (r in of) {
                val pcm = wav(File(dir, r["file"]!!.jsonPrimitive.content)); val a = r["a"]!!.jsonPrimitive.float; val b = r["b"]!!.jsonPrimitive.float
                val e = Endpointer(NoiseFloor()); var i = 0; var at = -1f
                while (i + 640 <= pcm.size && e.state != Endpointer.State.DONE && e.state != Endpointer.State.NOTHING) {
                    e.add(pcm.copyOfRange(i, i + 640)); i += 640
                    if (at < 0 && e.state == Endpointer.State.SPEAKING) at = i / 16000f
                }
                while (at < 0 && e.state == Endpointer.State.WAITING) e.add(pcm.copyOfRange(16000, 16640)) // the quiet of the same room, until it gives up
                if (at < 0) { if (e.unsure) maybe++; continue }
                noticed++; late += at - a
                if (e.state == Endpointer.State.DONE) { val end = i / 16000f; if (end < b) cut++ else lag += end - b } else open++
            }
            println("SCENE ${kind.padEnd(18)} noticed $noticed and perhaps $maybe of ${of.size}, ${"%.2f".format(late.sorted().getOrNull(late.size / 2) ?: 0f)} s after it began; cut off $cut, never over $open, over ${"%.2f".format(lag.average())} s after the end")
        }
        for (n in File(dir).list()!!.filter { it.startsWith("room_") }.sorted()) { // nobody speaks
            val pcm = wav(File(dir, n)); var false_ = 0; var maybe = 0; var i = 0; var e = Endpointer()
            while (i + 640 <= pcm.size) { e.add(pcm.copyOfRange(i, i + 640)); i += 640; if (e.state == Endpointer.State.SPEAKING) { false_++; e = Endpointer() } else if (e.state != Endpointer.State.WAITING) { if (e.unsure) maybe++; e = Endpointer() } }
            println("SCENE $n taken for a voice $false_ times, perhaps $maybe times more, in ${pcm.size / 16000} s")
        }
    }
}

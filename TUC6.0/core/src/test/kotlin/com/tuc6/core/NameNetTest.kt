package com.tuc6.core

import com.tuc6.core.wake.NameNet
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** TUC's own detector of "Jarvis", with the very file the app carries. */
class NameNetTest {
    private fun net() = NameNet(File("../app/src/main/assets/kws/jarvis.bin").inputStream())

    /** The surest it gets while [x] goes by in the pieces the microphone gives. */
    private fun surest(x: FloatArray): Float {
        val n = net(); var top = 0f; var i = 0
        while (i < x.size) { val m = minOf(1600, x.size - i); n.add(x.copyOfRange(i, i + m), m); top = maxOf(top, n.score()); i += m }
        return top
    }

    private fun clip(name: String): FloatArray {
        val b = javaClass.getResourceAsStream("/name/$name.wav")!!.readBytes()
        return FloatArray((b.size - 44) / 2) { ((b[44 + 2 * it].toInt() and 0xff) or (b[45 + 2 * it].toInt() shl 8)) / 32768f }
    }

    /** Voices it was not trained on: the name aloud, whispered, and said the Filipino way; and talk that sounds like it. */
    @Test fun itKnowsTheNameAloudAndWhispered() {
        for (n in listOf("aloud", "whispered", "filipino")) surest(clip(n)).let { assertTrue(it > 0.9f, "$n: $it") }
        for (n in listOf("travis", "tagalog")) surest(clip(n)).let { assertTrue(it < 0.5f, "$n: $it") }
        assertTrue(surest(FloatArray(48_000)) < 0.5f)
    }

    /** The phone must see the same picture and reach the same number as the training did (net_train.py, `net.npz`). */
    @Test fun itCountsLikeTheTrainingDid() {
        var seed = 1L
        val x = FloatArray(400 + 160 * (NameNet.T - 1)) { i ->
            seed = (seed * 1103515245L + 12345L) and 0x7fffffffL
            val t = i / 16000.0
            (0.2 * sin(2 * PI * (150 * t + 40 * t * t)) * (0.5 + 0.5 * sin(2 * PI * 3 * t)) + 0.05 * sin(2 * PI * 1800 * t) + 0.02 * (seed / 2147483648.0 - 0.5)).toFloat()
        }
        val n = net(); n.add(x, x.size)
        assertEquals(TRAINED, n.logit(), 0.05f)
    }

    @Test fun anotherFileIsRefused() { assertFailsWith<Exception> { NameNet(ByteArray(64).inputStream()) } }

    private companion object { const val TRAINED = -5.4498f }
}

package com.tuc6.core.wake

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * TUC's own small detector of the word "Jarvis", trained for this one job on about a thousand
 * synthetic voices, half of them turned into whispers, with the r of a Filipino mouth, in quiet
 * rooms and beside fans (tools/kws-eval/net_train.py; the idea is that of openWakeWord and
 * microWakeWord). It listens beside the keyword spotter, which knows letters but has never learned
 * whispers. It looks at the last 1.4 seconds as a picture of sound, and gives how sure it is.
 *
 * Feed it with [add]; [score] is worth asking only while someone speaks.
 */
class NameNet(file: InputStream) {
    private class Block(val k: Int, val step: Int, val spread: Int, val cin: Int, val cout: Int, val d: FloatArray, val p: FloatArray, val b: FloatArray)

    private val blocks: List<Block>
    private val w: FloatArray
    private val b: Float
    private val ear = MelEar()
    /** The last [T] lines, a ring; [at]: where the next one goes. */
    private val lines = Array(T) { FloatArray(MelEar.BANDS) }
    private var at = 0
    private var had = 0

    init {
        val f = ByteBuffer.wrap(file.use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
        require(f.remaining() > 20 && f.int == MAGIC && f.int == 1 && f.int == MelEar.BANDS && f.int == T) { "not a name net" }
        /** 8-bit weights: each of the [rows] has a scale of its own. */
        fun weights(rows: Int, each: Int): FloatArray { val s = FloatArray(rows) { f.float }; return FloatArray(rows * each) { f.get() * s[it / each] } }
        blocks = List(f.int) {
            val k = f.int; val step = f.int; val spread = f.int; val cin = f.int; val cout = f.int
            Block(k, step, spread, cin, cout, weights(cin, k), weights(cout, cin), FloatArray(cout) { f.float })
        }
        w = FloatArray(blocks.last().cout * 2) { f.float }
        b = f.float
    }

    /** [n] more samples, -1..1, as the microphone gave them. */
    fun add(x: FloatArray, n: Int) = ear.add(x, n) { line -> line.copyInto(lines[at]); at = (at + 1) % T; if (had < T) had++ }

    /** What was before is over: an order was said in between. */
    fun clear() { had = 0; ear.clear() }

    /** How sure it is that the name has just been said, 0..1. */
    fun score(): Float = if (had < T / 2) 0f else 1f / (1f + exp(-logit()))

    internal fun logit(): Float = run(picture())

    /** The last [T] lines, oldest first, each band against its own average and all by one spread. */
    private fun picture(): FloatArray {
        val n = MelEar.BANDS
        val x = FloatArray(T * n)
        // Not that much was heard yet: as if the first line had gone on before.
        for (t in 0 until T) { val i = max(t, T - had); lines[(at + i) % T].copyInto(x, t * n) }
        for (c in 0 until n) {
            var m = 0f
            for (t in 0 until T) m += x[t * n + c]
            m /= T
            for (t in 0 until T) x[t * n + c] -= m
        }
        var e = 0.0
        for (v in x) e += v * v
        val s = 1f / (sqrt(e / x.size).toFloat() + 0.3f)
        for (i in x.indices) x[i] *= s
        return x
    }

    /** [x]: time by bands. Convolutions over time only, one band at a time and then across the bands. */
    private fun run(x0: FloatArray): Float {
        var x = x0
        var t = T
        for (l in blocks) {
            val out = (t - (l.k - 1) * l.spread - 1) / l.step + 1
            val y = FloatArray(out * l.cout)
            val z = FloatArray(l.cin)
            for (o in 0 until out) {
                val from = o * l.step
                for (c in 0 until l.cin) { var s = 0f; val q = c * l.k; for (i in 0 until l.k) s += l.d[q + i] * x[(from + i * l.spread) * l.cin + c]; z[c] = s }
                for (c in 0 until l.cout) { var s = l.b[c]; val q = c * l.cin; for (i in 0 until l.cin) s += l.p[q + i] * z[i]; if (s > 0f) y[o * l.cout + c] = s }
            }
            x = y; t = out
        }
        val n = blocks.last().cout
        var s = b
        for (c in 0 until n) {
            var mean = 0f; var top = Float.NEGATIVE_INFINITY
            for (i in 0 until t) { val v = x[i * n + c]; mean += v; if (v > top) top = v }
            s += w[c] * mean / t + w[n + c] * top
        }
        return s
    }

    companion object {
        /** Lines it looks at: 1.4 s. */
        const val T = 140
        private const val MAGIC = 0x4E435554 // "TUCN"
    }
}

/** Sound as loudness in 40 bands of hearing, a line every 10 ms: what [NameNet] sees. The same as in net_train.py. */
internal class MelEar {
    private val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val rest = FloatArray(N + HOP)
    private var have = 0
    private val re = FloatArray(FFT)
    private val im = FloatArray(FFT)
    private val line = FloatArray(BANDS)
    /** For each band: its first bin, and the weights from there. */
    private val first = IntArray(BANDS)
    private val weight: Array<FloatArray>
    private val turnRe = FloatArray(FFT / 2) { cos(-2 * PI * it / FFT).toFloat() }
    private val turnIm = FloatArray(FFT / 2) { sin(-2 * PI * it / FFT).toFloat() }

    init {
        fun mel(f: Double) = 1127 * ln(1 + f / 700)
        val edge = DoubleArray(BANDS + 2) { mel(100.0) + (mel(7600.0) - mel(100.0)) * it / (BANDS + 1) }
        val bin = DoubleArray(FFT / 2 + 1) { mel(it * 16000.0 / FFT) }
        weight = Array(BANDS) { b ->
            val all = FloatArray(bin.size) { i -> max(0.0, min((bin[i] - edge[b]) / (edge[b + 1] - edge[b]), (edge[b + 2] - bin[i]) / (edge[b + 2] - edge[b + 1]))).toFloat() }
            val from = all.indexOfFirst { it > 0f }.coerceAtLeast(0)
            first[b] = from
            all.copyOfRange(from, all.indexOfLast { it > 0f }.coerceAtLeast(from) + 1)
        }
    }

    fun clear() { have = 0 }

    fun add(x: FloatArray, n: Int, each: (FloatArray) -> Unit) {
        var i = 0
        while (i < n) {
            val m = min(N - have, n - i)
            x.copyInto(rest, have, i, i + m); have += m; i += m
            if (have < N) return
            each(hear())
            rest.copyInto(rest, 0, HOP, N); have = N - HOP
        }
    }

    private fun hear(): FloatArray {
        re.fill(0f); im.fill(0f)
        for (i in 0 until N) re[REV[i]] = rest[i] * win[i]
        var len = 2
        while (len <= FFT) {
            val half = len / 2; val step = FFT / len
            var s = 0
            while (s < FFT) {
                for (k in 0 until half) {
                    val c = turnRe[k * step]; val d = turnIm[k * step]; val a = s + k; val b = a + half
                    val xr = re[b] * c - im[b] * d; val xi = re[b] * d + im[b] * c
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                }
                s += len
            }
            len *= 2
        }
        for (b in 0 until BANDS) {
            var e = 0f; val w = weight[b]; val f = first[b]
            for (i in w.indices) { val r = re[f + i]; val m = im[f + i]; e += w[i] * (r * r + m * m) }
            line[b] = ln(e + 1e-8f)
        }
        return line
    }

    companion object {
        const val BANDS = 40
        private const val N = 400
        private const val HOP = 160
        private const val FFT = 512
        private val REV = IntArray(FFT) { Integer.reverse(it) ushr 23 }
    }
}

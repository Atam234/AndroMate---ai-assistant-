package com.tuc6.core.hear

import com.tuc6.core.snap.TextMatch

/**
 * How a word sounds, not how it is spelled. Speech recognizers write English names the way a
 * Filipino voice says them ("pesbuk", "yutub", "mesinjer", "jikas", "plis tor"), so names are
 * compared by sound: f = p, v = b, z = s, c/q = k, e = i, o = u, "dy" = j, "sy" = sh, no silent letters.
 */
object Sound {
    private val VOWELS = setOf('a', 'i', 'u')

    /** The sounds of [s], words run together: "Play Store" and "pleystor" come out nearly the same. */
    fun key(s: String): String = squeeze(TextMatch.normalize(s).split(' ').joinToString("") { word(it) })

    private fun word(w0: String): String {
        var w = w0
        if (w.length > 3 && w.last() == 'e' && w[w.length - 2] !in "aeiou") w = w.dropLast(1) // store, tube
        if (w.length > 4 && w[0] in "ie" && w[1] == 's' && w[2] !in "aeiouy") w = w.drop(1) // "istor", "espotipay"
        for ((from, to) in PAIRS) w = w.replace(from, to)
        val out = StringBuilder()
        for ((i, c) in w.withIndex()) {
            val next = w.getOrNull(i + 1)
            out.append(
                when (c) {
                    'c' -> if (next != null && next in "eiy") "s" else "k"
                    'q' -> "k"
                    'x' -> "ks"
                    'f' -> "p"
                    'v' -> "b"
                    'z' -> "s"
                    'e' -> "i"
                    'o' -> "u"
                    'y' -> if (next != null && next in "aeiou") "y" else "i"
                    'h' -> ""
                    else -> c.toString()
                },
            )
        }
        return out.toString()
    }

    private val PAIRS = listOf(
        Regex("ph") to "p", Regex("th") to "t", Regex("ck") to "k", Regex("qu") to "kw", Regex("wh") to "w",
        Regex("sch|sh|siy|sy(?=[aeiou])") to "s", Regex("ch(?=[^aeiou])") to "k", Regex("tch|ch|tiy|ty(?=[aeiou])|ts") to "ç",
        Regex("dg(?=e)|diy|dy(?=[aeiou])|dj") to "j", Regex("oo|ou") to "u", Regex("ee|ea") to "i", Regex("ng(?![aeiou])") to "n",
    )

    private fun squeeze(s: String): String = buildString { for (c in s) if (isEmpty() || last() != c) append(c) }

    /**
     * 1 = sounds the same, 0 = nothing alike. A vowel off counts for less than a consonant off.
     * [name] is spelled as on the screen: its capitals may be said letter by letter ("ChatGPT", "BPI").
     */
    fun likeness(heard: String, name: String, how: How = How.VOICE): Float {
        val x = key(heard)
        return maxOf(alike(x, key(name), how), alike(x, key(spelledOut(name)), how))
    }

    /** How it was said. In a whisper b and p, d and t, g and k, j and ch are one and the same sound. */
    enum class How { VOICE, WHISPER }

    internal fun alike(x: String, y: String, how: How): Float =
        if (x.isEmpty() || y.isEmpty()) 0f else (1f - distance(x, y, how) / maxOf(x.length, y.length)).coerceIn(0f, 1f)

    /** "ChatGPT" → "Chat jipiti", "GCash" → "ji Cash". */
    private fun spelledOut(name: String): String =
        CAPITALS.replace(name) { m -> " " + m.value.map { LETTERS.getValue(it) }.joinToString("") + " " }

    private val CAPITALS = Regex("[A-Z]+(?![a-z])")
    private val LETTERS = ('A'..'Z').zip(
        "ey bi si di i ep ji eyts ay jey key el em en o pi kyu ar es ti yu bi dobolyu eks way zi".split(' '),
    ).toMap()

    private fun distance(x: String, y: String, how: How): Float {
        var prev = FloatArray(y.length + 1)
        for (j in 1..y.length) prev[j] = prev[j - 1] + drop(y[j - 1])
        for (i in 1..x.length) {
            val cur = FloatArray(y.length + 1)
            cur[0] = prev[0] + drop(x[i - 1])
            for (j in 1..y.length) cur[j] = minOf(prev[j] + drop(x[i - 1]), cur[j - 1] + drop(y[j - 1]), prev[j - 1] + swap(x[i - 1], y[j - 1], how))
            prev = cur
        }
        return prev[y.length]
    }

    private fun drop(c: Char) = if (c in VOWELS) 0.5f else 1f
    private fun swap(a: Char, b: Char, how: How): Float =
        if (a == b) 0f else if (a.code < SIDE && b.code < SIDE) (if (how == How.WHISPER) WHISPERED else SPOKEN)[a.code * SIDE + b.code] else 1f
    private fun swapped(a: Char, b: Char, how: How) = when {
        a == b -> 0f
        how == How.WHISPER && setOf(a, b) in TWINS -> 0.05f
        a in VOWELS && b in VOWELS -> 0.35f
        setOf(a, b) in CLOSE -> 0.4f
        else -> 1f
    }
    private val TWINS = listOf("bp", "dt", "gk", "jç").map { it.toSet() }.toSet()
    private val CLOSE = listOf("gj", "çs", "çt", "jd", "bp", "dt", "gk", "mn", "lr", "ks", "yi", "wu", "jç").map { it.toSet() }.toSet()

    /** Worked out once: an order is held against hundreds of names. */
    private const val SIDE = 256
    private val SPOKEN = table(How.VOICE)
    private val WHISPERED = table(How.WHISPER)
    private fun table(how: How) = FloatArray(SIDE * SIDE) { swapped((it / SIDE).toChar(), (it % SIDE).toChar(), how) }
}

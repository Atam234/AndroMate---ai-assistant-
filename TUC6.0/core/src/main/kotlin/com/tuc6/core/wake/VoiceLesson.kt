package com.tuc6.core.wake

import com.tuc6.core.hear.Sound
import kotlin.random.Random

/**
 * Learns how one person says the name. The keyword spotter learned English from English voices: a
 * "Jarvis" with a tapped r ("Jarbis", "Jabis") is mostly lost on it, spoken or whispered. So the
 * same model writes down what it hears when this person says the name, many times over from a few
 * recordings, and the spellings it keeps coming back to become keywords of this phone.
 * How much that helps is measured in docs/wake-eval.md.
 */
object VoiceLesson {
    /** Recordings asked for, each of them aloud and whispered. */
    const val TAKES = 3
    private const val RATE = 16000
    private const val VERSIONS = 10
    private const val MOST = 6
    private const val MOST_WHISPERED = 12
    private const val PIECES = 9

    /**
     * The same recording as it might be next time: a little earlier or later, faster or slower, in a
     * louder room; lifted by [Agc] as the ear does. The first one is the recording itself.
     */
    fun versions(take: ShortArray, seed: Int = 0): List<FloatArray> = List(VERSIONS) { v ->
        val r = Random(seed * 100 + v)
        val speed = if (v == 0) 1f else floatArrayOf(1f, 0.94f, 1.06f)[v % 3]
        val lead = if (v == 0) 0 else r.nextInt(5) * RATE / 25
        val noise = if (v == 0) 0f else floatArrayOf(0.0001f, 0.00016f, 0.00025f)[v % 3]
        val n = (take.size / speed).toInt()
        val x = FloatArray(PAD + lead + n + PAD)
        for (i in 0 until n) {
            val at = i * speed
            val a = at.toInt().coerceAtMost(take.size - 1)
            val b = (a + 1).coerceAtMost(take.size - 1)
            x[PAD + lead + i] = (take[a] + (take[b] - take[a]) * (at - a)) / 32768f
        }
        // The hum of a room: more low than high.
        var low = 0f
        if (noise > 0f) for (i in x.indices) { low = 0.7f * low + 0.3f * (r.nextFloat() * 2f - 1f); x[i] += low * noise * 4f }
        x.also { Agc().process(it) }
    }

    /**
     * The spellings worth listening for, out of everything the model wrote ([written], the pieces of
     * each version): those it wrote more than once and that sound like [name]. Ordinary words are
     * left out however often they came up, or every "Davis" on the radio would wake TUC. Whispered
     * ones may stay: they only count while someone whispers.
     */
    fun pick(written: List<List<String>>, name: String, whispered: Boolean, vocab: Set<String>, built: List<String>): List<String> {
        val how = if (whispered) Sound.How.WHISPER else Sound.How.VOICE
        return written.map { w -> w.map { if (it.startsWith(' ')) "▁" + it.drop(1) else it } }
            .filter { w -> w.size in 2..PIECES && w.all { it in vocab } }
            .groupingBy { it }.eachCount().entries
            .filter { (w, n) -> n >= 2 && word(w).let { (whispered || it !in ORDINARY) && Sound.likeness(it.replace("_", ""), name, how) >= 0.5f } }
            .sortedByDescending { it.value }
            .map { it.key.joinToString(" ") }
            .filter { it !in built }
            .take(if (whispered) MOST_WHISPERED else MOST)
    }

    private fun word(w: List<String>) = w.joinToString("").replace("'", "").trimStart('▁').replace('▁', '_').uppercase()

    /** Words people do say, that the model may take the name for. */
    private val ORDINARY = setOf(
        "DAVIS", "CHARLES", "JACKS", "JACK", "JACKIES", "JOBS", "JOB", "JOB_IS", "JUDGE", "JUDGES", "JERSEYS", "JOCKEYS", "CHAD", "JOHN", "JOHNS", "JAMES", "JAZZ", "JAZZIE", "JEFF", "JEFFERS",
        "JAVA", "JAVAS", "JAVIS", "JAVA_IS", "JARS", "JAR", "JABBY", "GARBAGE", "SERVICE", "HARVEST", "HARRIS", "TRAVIS", "MARVIN", "TRAVELS", "CHARGES", "CHARTIST", "ARTIST", "CHOICE", "JOYCE", "JUICE", "JOICE",
        "CHAPTERS", "CHARMS", "GRAVES", "DRIVES", "DRIVERS", "RIVERS", "THIS", "THAT_IS", "THERE_IS", "JUST", "JUSTICE", "CHAIRS", "GARDENS", "JEWISH", "BOB_IS", "JOE_IS", "JOBIT", "CARVES", "NARVES", "STOP",
    )
    private const val PAD = RATE * 4 / 10
}

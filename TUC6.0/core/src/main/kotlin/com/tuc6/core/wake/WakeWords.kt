package com.tuc6.core.wake

/**
 * How sure the ear must be before it answers. Boost and threshold go to the on-device keyword
 * spotter (sherpa-onnx), the last number to Porcupine. Chosen by streaming synthetic voices (normal,
 * 10 and 30 times quieter, with and without noise) and confusable sentences through the spotter.
 */
enum class WakeSensitivity(val label: String, val boost: Float, val threshold: Float, val porcupine: Float, /** How sure [NameNet] must be. */ val sure: Float) {
    LOW("Low", 1.5f, 0.20f, 0.5f, 0.97f),
    MEDIUM("Medium", 2.0f, 0.08f, 0.65f, 0.95f),
    HIGH("High", 2.0f, 0.05f, 0.8f, 0.9f);

    companion object {
        fun parse(s: String?): WakeSensitivity = entries.firstOrNull { it.name == s } ?: HIGH
    }
}

/**
 * Turns the wake name into keyword lines for the on-device keyword spotter. The model hears
 * sub-word pieces (a SentencePiece unigram vocabulary of 500), so "JARVIS" becomes "▁JA R VI S".
 */
object WakeWords {
    /**
     * The tuned lines for Jarvis: the usual pieces, two other ways the model may split the same
     * sound, and "Jarbis". The rest is how the model writes the name with a tapped Filipino r: it
     * loses the r and hears "Jabbys", "Jadies". Each was kept only because no sentence without the
     * name set it off (docs/wake-eval.md). Also in assets/kws/keywords.txt.
     */
    val JARVIS = listOf(
        "▁JA R VI S", "▁JA R V IS", "▁ J AR VI S", "▁JA R B IS",
        "▁JA B B Y ' S", "▁JA B I E CE", "▁JA D IES", "▁JA R DI S", "▁JA D ▁BE ES", "▁JA P IES", "▁CHA D ▁THESE", "▁CHA D IES",
    )

    /** Keyword lines ("pieces @NAME") for [name]; empty when the name cannot be spelled in pieces. */
    fun lines(name: String, vocab: Map<String, Float>): List<String> {
        val word = normalize(name)
        if (word.isEmpty()) return emptyList()
        val tag = "@" + word.replace(' ', '_')
        if (word == "JARVIS") return JARVIS.map { "$it $tag" }
        val spellings = buildList {
            add(word)
            // Filipino ears and mouths swap V and B (and F and P): "Jarbis", "Prayday".
            if ('V' in word) add(word.replace('V', 'B'))
            if ('F' in word) add(word.replace('F', 'P'))
        }
        return spellings.mapNotNull { segment(it, vocab) }.distinct().map { "$it $tag" }
    }

    /** "Stop", without the name before it: listened for only while TUC is doing something. */
    const val STOP = "STOP1"
    /**
     * The one steering word the model knows well, spoken and whispered. "Tigil" and "tama na" it does
     * not, and it takes "pababa" for "pataas" (docs/wake-eval.md): those need the name first.
     */
    const val STOP_LINE = "▁ST O P @$STOP"

    /** The tag of the spellings that count only when it was a whisper. No name can be spelled like it. */
    const val WHISPER = "WHISPER1"

    /**
     * How the model writes a whispered "Jarvis": with no voice in it, J is heard as CH and V as F or
     * nothing. Found by letting the model write down whispered clips (docs/wake-eval.md). "Java is"
     * sounds the same to it, so in a normal voice these do not count ([SecondLook.whispering]).
     */
    private val JARVIS_WHISPERED = listOf(
        "▁CHA R VI S", "▁CHA R V IS", "▁CHA R F IS", "▁JA V AS", "▁JA VI S", "▁JA R V AS", "▁JO VI CE", "▁JO B ▁IS",
    )
    private val BREATH = listOf("J" to "CH", "B" to "P", "D" to "T", "G" to "K", "V" to "F", "Z" to "S")

    /** Keyword lines for [name] when it is whispered: every voiced sound becomes its voiceless twin. */
    fun whispered(name: String, vocab: Map<String, Float>): List<String> {
        val word = normalize(name)
        if (word.isEmpty()) return emptyList()
        if (word == "JARVIS") return JARVIS_WHISPERED.map { "$it @$WHISPER" }
        val all = BREATH.fold(word) { w, (from, to) -> w.replace(from, to) }
        val first = BREATH.firstOrNull { word.startsWith(it.first) }?.let { it.second + word.drop(1) } ?: word
        return listOf(all, first).distinct().filter { it != word }.mapNotNull { segment(it, vocab) }.map { "$it @$WHISPER" }
    }

    /** Upper-case letters and single spaces only, as the model's vocabulary is written. */
    fun normalize(name: String): String =
        name.uppercase().replace(Regex("[^A-Z' ]"), " ").trim().replace(Regex("\\s+"), " ")

    /**
     * The most likely split into pieces (Viterbi over the unigram log-probabilities), with "▁" in
     * front of every word as SentencePiece writes it. Null when some letter has no piece.
     */
    fun segment(text: String, vocab: Map<String, Float>): String? {
        if (vocab.isEmpty()) return null
        val s = text.split(' ').filter { it.isNotEmpty() }.joinToString("") { "▁$it" }
        val n = s.length
        if (n == 0) return null
        val best = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }.also { it[0] = 0f }
        val from = IntArray(n + 1) { -1 }
        val longest = vocab.keys.maxOf { it.length }
        for (end in 1..n) {
            for (start in maxOf(0, end - longest) until end) {
                if (best[start] == Float.NEGATIVE_INFINITY) continue
                val score = vocab[s.substring(start, end)] ?: continue
                if (best[start] + score > best[end]) { best[end] = best[start] + score; from[end] = start }
            }
        }
        if (from[n] < 0) return null
        val pieces = ArrayList<String>()
        var end = n
        while (end > 0) { val start = from[end]; pieces.add(s.substring(start, end)); end = start }
        return pieces.asReversed().joinToString(" ")
    }

    /** Reads assets/kws/vocab.txt: one "piece<TAB>log-probability" per line. */
    fun parseVocab(text: String): Map<String, Float> = text.lineSequence()
        .mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(0, tab) to (line.substring(tab + 1).trim().toFloatOrNull() ?: return@mapNotNull null)
        }
        .filterNot { it.first.startsWith("<") }
        .toMap()
}

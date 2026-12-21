package com.tuc6.core.agent

/**
 * Finding "si Mama" in the phone's contacts (AndroMate looks people up by name the same way,
 * through termux-contact-list). Family words also match how people save them: "Mama" finds
 * "Mommy", "Nanay" or "Mom".
 */
object ContactMatch {
    data class Entry(val name: String, val number: String)

    private val FAMILY = listOf(
        setOf("mama", "mommy", "mami", "mom", "nanay", "inay", "ina", "mother", "ma", "mudra"),
        setOf("papa", "daddy", "dadi", "dad", "tatay", "itay", "father", "pa", "pudra"),
        setOf("lola", "grandma", "lolah", "nanay lola"),
        setOf("lolo", "grandpa", "tatay lolo"),
        setOf("kuya", "bro", "brother"),
        setOf("ate", "sis", "sister"),
        setOf("asawa", "mahal", "hubby", "wifey", "love", "babe", "honey", "misis", "mister"),
    )

    /** Words that may stand for [who]: the name itself and its family synonyms. */
    fun names(who: String): List<String> {
        val w = who.lowercase().trim().removePrefix("si ").removePrefix("kay ").removePrefix("my ").trim()
        val group = FAMILY.firstOrNull { w in it }
        return listOf(w) + (group?.filter { it != w } ?: emptyList())
    }

    /** The best entry for [who], or null. Exact name beats a first word, which beats a part. */
    fun best(who: String, entries: List<Entry>): Entry? {
        val wanted = names(who)
        var best: Entry? = null
        var bestScore = 0
        for (e in entries) {
            if (e.number.count { it.isDigit() } < 3) continue
            val n = e.name.lowercase().trim()
            val words = n.split(Regex("[\\s.,()-]+")).filter { it.isNotBlank() }
            val score = wanted.withIndex().maxOf { (i, w) ->
                val s = when {
                    n == w -> 40
                    words.firstOrNull() == w -> 30
                    w in words -> 25
                    n.startsWith(w) -> 20
                    w.length >= 3 && n.contains(w) -> 10
                    else -> 0
                }
                if (i == 0) s else s / 2 // the word said beats its synonyms
            }
            if (score > bestScore) { best = e; bestScore = score }
        }
        return best
    }

    /** For wa.me links: digits only, a Philippine "09..." number as "639...". */
    fun international(number: String, country: String = "63"): String {
        val plus = number.trim().startsWith("+")
        val d = number.filter { it.isDigit() }
        return when {
            plus -> d
            d.startsWith("00") -> d.drop(2)
            d.startsWith("0") && d.length == 11 -> country + d.drop(1)
            d.length == 10 && d.startsWith("9") -> country + d
            else -> d
        }
    }
}

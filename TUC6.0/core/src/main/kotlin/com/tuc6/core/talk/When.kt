package com.tuc6.core.talk

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The days a sentence speaks of: "kahapon", "noong Lunes", "last week", "3 araw na ang nakaraan". */
object When {
    private const val PAST = "(?:noong|nung|noon|nakaraang|nakaraan na|last|this past|on)"
    private val DAYS = mapOf(
        "lunes" to DayOfWeek.MONDAY, "martes" to DayOfWeek.TUESDAY, "miyerkules" to DayOfWeek.WEDNESDAY, "miyerkoles" to DayOfWeek.WEDNESDAY, "huwebes" to DayOfWeek.THURSDAY,
        "biyernes" to DayOfWeek.FRIDAY, "sabado" to DayOfWeek.SATURDAY,
        "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
    )
    private val COUNT = mapOf("isang" to 1, "isa" to 1, "dalawang" to 2, "tatlong" to 3, "apat na" to 4, "limang" to 5, "anim na" to 6, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6)
    private val AGO = Regex("(?i)\\b(\\d{1,2}|${COUNT.keys.joinToString("|")}) (araw|linggo|days?|weeks?) (?:na )?(?:ang )?(?:nakaraan|nakakaraan|nakalipas|ago)\\b")
    private val YESTERDAY = Regex("(?i)\\b(?:kahapon|kagabi|yesterday|last night)\\b")
    private val BEFORE = Regex("(?i)\\b(?:kamakalawa|(?:noong|nung) isang araw|(?:the )?(?:day before yesterday|other day))\\b")
    private val TODAY = Regex("(?i)\\b(?:kanina(?:ng (?:umaga|tanghali|hapon|gabi))?|ngayong araw|earlier(?: today)?|today|this (?:morning|afternoon))\\b")
    private val WEEK = Regex("(?i)\\b(?:(?:noong |nung )?(?:nakaraang|isang) linggo|last week)\\b")
    private val MONTH = Regex("(?i)\\b(?:(?:noong |nung )?(?:nakaraang|isang) buwan|last month)\\b")
    private val DAY = Regex("(?i)\\b(?:$PAST )?(?:araw ng )?(${DAYS.keys.joinToString("|")})\\b")
    private val SUNDAY = Regex("(?i)\\b(?:noong|nung) (?:araw ng )?linggo\\b")
    private val ALL = listOf(AGO, YESTERDAY, BEFORE, TODAY, WEEK, MONTH, SUNDAY, DAY)

    /** From the first to the last moment of it; null when no time is named. */
    fun of(said: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): LongRange? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun days(from: LocalDate, to: LocalDate = from) = from.atStartOfDay(zone).toInstant().toEpochMilli()..to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        AGO.find(said)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: COUNT[m.groupValues[1].lowercase()] ?: 1
            val weeks = m.groupValues[2].lowercase().let { it.startsWith("l") || it.startsWith("w") }
            return if (weeks) days(today.minusDays(n * 7L + 3), today.minusDays(n * 7L - 3)) else days(today.minusDays(n.toLong()))
        }
        // "Kagabi" goes on past midnight.
        if (YESTERDAY.containsMatchIn(said)) return days(today.minusDays(1)).let { if (Regex("(?i)kagabi|last night").containsMatchIn(said)) it.first..it.last + 5 * 3_600_000L else it }
        if (BEFORE.containsMatchIn(said)) return days(today.minusDays(3), today.minusDays(2))
        if (WEEK.containsMatchIn(said)) { val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusDays(7); return days(monday, monday.plusDays(6)) }
        if (MONTH.containsMatchIn(said)) { val first = today.withDayOfMonth(1).minusMonths(1); return days(first, first.plusMonths(1).minusDays(1)) }
        if (SUNDAY.containsMatchIn(said)) return days(today.with(TemporalAdjusters.previous(DayOfWeek.SUNDAY)))
        DAY.find(said)?.let { return days(today.with(TemporalAdjusters.previous(DAYS.getValue(it.groupValues[1].lowercase())))) }
        if (TODAY.containsMatchIn(said)) return days(today)
        return null
    }

    /** [said] without the words for the time. */
    fun without(said: String): String = ALL.fold(said) { s, r -> r.replace(s, " ") }.replace(Regex("\\s+"), " ").trim()
}

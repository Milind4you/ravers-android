package com.ravers.app.core.util

import kotlinx.datetime.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Date formatting helpers mirroring the iOS DateFormatter patterns. */
object Fmt {
    /**
     * Names saved in all capitals ("VOID FREQUENCY") read as shouting next to Title Case UI, so they
     * show in title case ("Void Frequency"). Mixed-case names stay as written. Short words (DJ, B2B)
     * and words with digits (004, SIN-1) keep their capitals.
     */
    fun displayName(name: String): String {
        val letters = name.filter { it.isLetter() }
        if (letters.length < 4 || letters.any { it.isLowerCase() }) return name
        return name.split(" ").joinToString(" ") { w ->
            val n = w.count { it.isLetter() }
            if (n <= 2 || w.any { it.isDigit() }) w else w.lowercase().replaceFirstChar { it.uppercase() }
        }
    }
    private fun format(instant: Instant, pattern: String): String =
        DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
            .withZone(ZoneId.systemDefault())
            .format(java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds()))

    /** "Sat, 8 Aug" (sentence case in 2a). */
    fun dateBadge(date: Instant) = format(date, "EEE, d MMM")

    /** Party date pill / meta: "Sat 28 Nov · 9 PM" (minutes shown only when not on the hour: "9:30 PM"). */
    fun partyDate(date: Instant): String {
        val minutes = java.time.Instant.ofEpochMilli(date.toEpochMilliseconds()).atZone(ZoneId.systemDefault()).minute
        return format(date, if (minutes == 0) "EEE d MMM · h a" else "EEE d MMM · h:mm a")
    }

    /** "Tonight" or "Tomorrow" when [date] falls on today or tomorrow in the phone's zone, else null. */
    fun relativeDay(date: Instant, now: java.time.LocalDate = java.time.LocalDate.now()): String? {
        val day = java.time.Instant.ofEpochMilli(date.toEpochMilliseconds()).atZone(ZoneId.systemDefault()).toLocalDate()
        return when (day) {
            now -> "Tonight"
            now.plusDays(1) -> "Tomorrow"
            else -> null
        }
    }

    /** "Friday, 13 Nov". */
    fun longDay(date: Instant) = format(date, "EEEE, d MMM")

    /** "3 saved", "1 party", "2 parties": counts without zero padding, with the right plural. */
    fun count(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"

    fun pattern(date: Instant, pattern: String) = format(date, pattern)

    /** `Date.formatted(date: .abbreviated, time: .shortened)` */
    fun dateTime(date: Instant) = format(date, "d MMM yyyy, h:mm a")

    /** `Date.formatted(date: .abbreviated, time: .omitted)` */
    fun date(date: Instant) = format(date, "d MMM yyyy")

    fun time(date: Instant) = format(date, "h:mm a")

    /** Indian-style grouping for rupee amounts: 1,23,456. */
    fun rupees(amount: Int): String = rupees(amount.toLong())

    /** Same as [rupees] for Long amounts (wallet tokens are bigint on the server). */
    fun rupees(amount: Long): String {
        // Done by hand: JVM/Android locale data disagree on lakh grouping for en-IN.
        val digits = if (amount == Long.MIN_VALUE) "9223372036854775808" else kotlin.math.abs(amount).toString()
        val grouped = if (digits.length <= 3) digits else {
            val head = digits.dropLast(3)
            head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
        }
        return (if (amount < 0) "-₹" else "₹") + grouped
    }

    /** Short words kept lowercase inside a Title case display line ("You're on the List"). */
    private val titleSmallWords = setOf("a", "an", "the", "and", "but", "or", "nor", "for", "of", "on", "at", "to", "by", "in", "as")

    /**
     * Title case for Display text (2b): capitalises the first letter of each word except short joining
     * words in the middle. Words that already hold a capital (RAVERS, DJ, McQueen) and line breaks are kept.
     * Display only: TalkBack and stored data keep the text as written.
     */
    fun titleCase(text: String): String {
        val parts = text.split(Regex("(?<=\\s)|(?=\\s)"))
        val words = parts.indices.filter { parts[it].isNotBlank() }
        return parts.mapIndexed { i, w ->
            val edge = i == words.firstOrNull() || i == words.lastOrNull()
            when {
                w.isBlank() || w.any { it.isUpperCase() } || !w.first().isLowerCase() -> w
                !edge && w.lowercase() in titleSmallWords -> w
                else -> w.replaceFirstChar { it.uppercase() }
            }
        }.joinToString("")
    }
}

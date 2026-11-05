package com.ravers.app.core.util

import kotlinx.datetime.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Date formatting helpers mirroring the iOS DateFormatter patterns. */
object Fmt {
    private fun format(instant: Instant, pattern: String): String =
        DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
            .withZone(ZoneId.systemDefault())
            .format(java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds()))

    /** "SAT, 8 AUG" */
    fun dateBadge(date: Instant) = format(date, "EEE, d MMM").uppercase()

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
}

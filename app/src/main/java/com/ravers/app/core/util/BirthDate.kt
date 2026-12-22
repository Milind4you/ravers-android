package com.ravers.app.core.util

import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "4 May 2001": the month in words, so a swapped day and month is easy to spot. */
fun birthDateText(date: LocalDate): String =
    date.toJavaLocalDate().format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))

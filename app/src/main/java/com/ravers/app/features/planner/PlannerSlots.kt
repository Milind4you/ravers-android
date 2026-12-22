package com.ravers.app.features.planner

import com.ravers.app.core.model.Event
import com.ravers.app.features.party.OTHER_CITIES
import com.ravers.app.features.party.POPULAR_CITIES
import com.ravers.app.features.party.canonicalCity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/** Days someone asked about, with the words to say them back: "tonight", "on Fri 25 Dec". */
data class Days(val from: LocalDate, val to: LocalDate, val label: String) {
    operator fun contains(day: LocalDate) = day in from..to
}

/** The facts picked out of one message. Null or empty means it was not mentioned. */
data class Slots(
    val city: String? = null,
    val genres: List<String> = emptyList(),
    val days: Days? = null,
    val budget: Int? = null,
    val kinds: Set<String> = emptySet(),
    val party: Event? = null,
    val cheaper: Boolean = false,
    val another: Boolean = false,
    val warm: Boolean = false,
)

private val CITY_NAMES = POPULAR_CITIES + OTHER_CITIES
private val CITY_WORDS = listOf("delhi", "ncr", "gurgaon", "gurugram", "noida", "ghaziabad", "faridabad", "bombay", "thane", "bangalore", "calcutta", "madras",
    "secunderabad", "anjuna", "vagator", "panjim", "mohali", "cochin", "mysore", "mangalore", "pondicherry", "trivandrum", "vizag", "baroda", "banaras")

/** Common music names, as people type them, to the app's genre names. */
private val GENRES = listOf(
    "melodic techno" to "Melodic Techno", "melodic" to "Melodic Techno", "drum and bass" to "Drum & Bass", "drum n bass" to "Drum & Bass", "dnb" to "Drum & Bass",
    "jungle" to "Drum & Bass", "hard techno" to "Techno", "techno" to "Techno", "industrial" to "Industrial", "tech house" to "House", "deep house" to "House",
    "afro house" to "House", "house" to "House", "minimal" to "Minimal", "psytrance" to "Psytrance", "psy trance" to "Psytrance", "psy" to "Psytrance", "trance" to "Psytrance",
    "bass" to "Bass",
)

/** Words for clothes to the shop's category names. */
private val KINDS = listOf(
    "t shirt" to "T-SHIRTS", "tshirt" to "T-SHIRTS", "tshirts" to "T-SHIRTS", "tee" to "T-SHIRTS", "tees" to "T-SHIRTS", "shirt" to "T-SHIRTS", "top" to "T-SHIRTS",
    "hoodie" to "HOODIES", "hoodies" to "HOODIES", "hoody" to "HOODIES", "sweatshirt" to "HOODIES", "jacket" to "JACKETS", "jackets" to "JACKETS", "bomber" to "JACKETS", "coat" to "JACKETS",
    "cargo" to "BOTTOMS", "cargos" to "BOTTOMS", "pants" to "BOTTOMS", "trousers" to "BOTTOMS", "jeans" to "BOTTOMS", "bottoms" to "BOTTOMS",
    "cap" to "HEADWEAR", "caps" to "HEADWEAR", "hat" to "HEADWEAR", "chain" to "ACCESSORIES", "chains" to "ACCESSORIES", "accessory" to "ACCESSORIES", "accessories" to "ACCESSORIES", "jewellery" to "ACCESSORIES",
    "shoe" to "SHOES", "shoes" to "SHOES", "sneakers" to "SHOES", "boots" to "SHOES",
)

private fun has(text: String, phrase: String) = " $text ".contains(" $phrase ")
private fun hasAny(text: String, vararg phrases: String) = phrases.any { has(text, it) }

internal fun readSlots(message: String, parties: List<Event>, today: LocalDate): Slots {
    val list = words(message)
    val text = list.joinToString(" ")
    val city = findCity(list, text)
    val budget = findBudget(text)
    val found = GENRES.filter { has(text, it.first) }
    val genres = when {
        found.isEmpty() -> emptyList()
        // "melodic techno" is one genre, so the shorter names inside it are dropped.
        else -> found.filter { a -> found.none { b -> b.first != a.first && " ${b.first} ".contains(" ${a.first} ") } }.map { it.second }.distinct()
    }
    return Slots(
        city = city,
        genres = genres,
        days = findDays(list, text, today),
        budget = budget,
        kinds = KINDS.filter { has(text, it.first) }.map { it.second }.toSet(),
        party = findParty(text, parties),
        cheaper = hasAny(text, "cheaper", "cheapest", "cheap", "less expensive", "sasta", "sasti", "saste", "lower price", "too expensive", "mehenga", "mehnga"),
        another = hasAny(text, "something else", "anything else", "what else", "another", "another one", "other options", "different", "aur", "aur kuch", "more options", "after that"),
        warm = hasAny(text, "warm", "cold", "winter", "garam", "thand", "sardi", "open air", "outdoor"),
    )
}

private fun findCity(list: List<String>, text: String): String? {
    (CITY_NAMES.map { it.lowercase() } + CITY_WORDS).filter { has(text, it) }.maxByOrNull { it.length }?.let { return canonicalCity(it) }
    // One slip of the finger: "mumbia", "banglore".
    for (w in list) if (w.length >= 5) (CITY_NAMES.map { it.lowercase() } + CITY_WORDS).firstOrNull { it.length >= 5 && it[0] == w[0] && oneTypo(w, it) }?.let { return canonicalCity(it) }
    return null
}

/** True when one letter is wrong, missing, extra or swapped with its neighbour. */
internal fun oneTypo(a: String, b: String): Boolean {
    if (abs(a.length - b.length) > 1) return false
    var i = 0
    while (i < a.length && i < b.length && a[i] == b[i]) i++
    val x = a.substring(i)
    val y = b.substring(i)
    if (x.isEmpty() || y.isEmpty()) return true
    return x.drop(1) == y.drop(1) || x.drop(1) == y || x == y.drop(1) ||
        (x.length > 1 && y.length > 1 && x[0] == y[1] && x[1] == y[0] && x.drop(2) == y.drop(2))
}

private fun findParty(text: String, parties: List<Event>): Event? =
    parties.filter { val n = words(it.name).joinToString(" "); n.length >= 5 && has(text, n) }.maxByOrNull { it.name.length }

private fun findBudget(text: String): Int? {
    val limit = Regex("\\b(?:under|below|less than|within|upto|up to|max|budget|budget of|rs|inr|around|about|only)(?: rs| inr| of| is)* (\\d+)\\s?(k|thousand|hazar|hazaar)?\\b").find(text)
        ?: Regex("\\b(\\d+)\\s?(k|thousand|hazar|hazaar)\\b").find(text)
        ?: Regex("\\b(\\d{3,6})\\b(?= ?(?:rs|rupees|rupaye|bucks|inr|ke andar|se kam|tak|budget))()").find(text)
        ?: return null
    val n = limit.groupValues[1].toLongOrNull() ?: return null
    val value = if (limit.groupValues[2].isNotEmpty()) n * 1000 else n
    return value.takeIf { it in 100..1_000_000 }?.toInt()
}

private val WEEKDAYS = mapOf("monday" to 1, "tuesday" to 2, "wednesday" to 3, "thursday" to 4, "friday" to 5, "saturday" to 6, "sunday" to 7,
    "mon" to 1, "tue" to 2, "wed" to 3, "thu" to 4, "fri" to 5, "sat" to 6, "shukravar" to 5, "shanivar" to 6, "ravivar" to 7)

private fun label(d: LocalDate) = "on " + d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH))

private fun findDays(list: List<String>, text: String, today: LocalDate): Days? {
    fun one(d: LocalDate, label: String = label(d)) = Days(d, d, label)
    // "25 dec", "25th of december", "dec 25"
    list.forEachIndexed { i, w ->
        val month = Month.entries.firstOrNull { m -> val n = m.name.lowercase(); w == n || w == n.take(3) || (w == "sept" && m == Month.SEPTEMBER) } ?: return@forEachIndexed
        val near = listOfNotNull(list.getOrNull(i - 1), list.getOrNull(i - 2)?.takeIf { list[i - 1] == "of" }, list.getOrNull(i + 1))
        val day = near.firstNotNullOfOrNull { it.removeSuffix("st").removeSuffix("nd").removeSuffix("rd").removeSuffix("th").toIntOrNull()?.takeIf { n -> n in 1..31 } }
        if (day == null) {
            // "may" and "march" are also plain words, so a month alone needs "in" before it.
            if (list.getOrNull(i - 1) != "in") return@forEachIndexed
            val first = LocalDate.of(if (month < today.month) today.year + 1 else today.year, month, 1)
            return Days(maxOf(first, today), first.plusMonths(1).minusDays(1), "in " + w.replaceFirstChar(Char::uppercase))
        }
        val date = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return@forEachIndexed
        return one(if (date < today) date.plusYears(1) else date)
    }
    if (hasAny(text, "new year", "new years", "nye", "new years eve")) {
        val eve = LocalDate.of(today.year, 12, 31).let { if (today.dayOfYear <= 1) today else it }
        return Days(eve, if (eve == today && today.dayOfYear == 1) eve else eve.plusDays(1), "for New Year")
    }
    if (hasAny(text, "christmas", "xmas")) return Days(LocalDate.of(today.year, 12, 24).coerceAtLeast(today), maxOf(LocalDate.of(today.year, 12, 25), today), "for Christmas")
    if (hasAny(text, "tonight", "today", "aaj")) return one(today, "tonight")
    if (hasAny(text, "tomorrow", "tmrw", "kal")) return one(today.plusDays(1), "tomorrow")
    if (has(text, "next weekend")) { val f = friday(today).let { if (today >= it) it.plusDays(7) else it }.let { if (friday(today) > today) it.plusDays(7) else it }; return Days(f, f.plusDays(2), "next weekend") }
    if (hasAny(text, "weekend")) { val f = friday(today); return Days(maxOf(f, today), f.plusDays(2), "this weekend") }
    if (has(text, "next week")) { val m = today.plusDays((8 - today.dayOfWeek.value).toLong()); return Days(m, m.plusDays(6), "next week") }
    if (has(text, "this week")) return Days(today, today.plusDays((7 - today.dayOfWeek.value).toLong()), "this week")
    if (has(text, "this month")) return Days(today, today.withDayOfMonth(today.lengthOfMonth()), "this month")
    list.firstNotNullOfOrNull { WEEKDAYS[it] }?.let { d ->
        return one(today.plusDays(((d - today.dayOfWeek.value + 7) % 7).toLong()))
    }
    return null
}

/** Friday of the current week (Monday to Sunday). */
private fun friday(today: LocalDate) = today.plusDays((DayOfWeek.FRIDAY.value - today.dayOfWeek.value).toLong())

private val PLACES = mapOf(
    "Mumbai" to (19.08 to 72.88), "Delhi-NCR" to (28.61 to 77.21), "Bengaluru" to (12.97 to 77.59), "Hyderabad" to (17.39 to 78.49), "Pune" to (18.52 to 73.86),
    "Goa" to (15.49 to 73.83), "Chennai" to (13.08 to 80.27), "Kolkata" to (22.57 to 88.36), "Chandigarh" to (30.73 to 76.78), "Ahmedabad" to (23.02 to 72.57),
    "Jaipur" to (26.91 to 75.79), "Agra" to (27.18 to 78.01), "Indore" to (22.72 to 75.86), "Kochi" to (9.93 to 76.27), "Lucknow" to (26.85 to 80.95),
    "Nagpur" to (21.15 to 79.09), "Nashik" to (20.0 to 73.79), "Surat" to (21.17 to 72.83), "Dehradun" to (30.32 to 78.03), "Udaipur" to (24.59 to 73.71),
)

/** Rough straight-line kilometres between two cities, or null when one is not on the small map. */
internal fun kmBetween(a: String, b: String): Int? {
    val (lat1, lon1) = PLACES[canonicalCity(a)] ?: return null
    val (lat2, lon2) = PLACES[canonicalCity(b)] ?: return null
    return (hypot(lat1 - lat2, (lon1 - lon2) * cos(Math.toRadians((lat1 + lat2) / 2))) * 111).toInt()
}

/** Cities whose winter nights call for a layer. */
internal val COLD_CITIES = setOf("Delhi-NCR", "Chandigarh", "Jaipur", "Agra", "Lucknow", "Dehradun", "Amritsar", "Ludhiana", "Shimla", "Manali", "Gangtok", "Shillong", "Rishikesh")

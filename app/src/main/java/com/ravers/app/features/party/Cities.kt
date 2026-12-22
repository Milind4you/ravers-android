package com.ravers.app.features.party

/** The cities the picker shows in its grid, in order. Names are what the app shows and filters by. */
val POPULAR_CITIES = listOf(
    "Mumbai", "Delhi-NCR", "Bengaluru", "Hyderabad", "Pune",
    "Goa", "Chennai", "Kolkata", "Chandigarh", "Ahmedabad",
)

/** More Indian cities for the picker's A to Z list (cities with parties are added to it as well). */
val OTHER_CITIES = listOf(
    "Agra", "Ajmer", "Amritsar", "Aurangabad", "Bhopal", "Bhubaneswar", "Coimbatore", "Dehradun",
    "Gangtok", "Guwahati", "Indore", "Jaipur", "Jodhpur", "Kochi", "Kozhikode", "Lucknow", "Ludhiana",
    "Madurai", "Mangaluru", "Manali", "Mysuru", "Nagpur", "Nashik", "Patna", "Puducherry", "Raipur",
    "Rajkot", "Ranchi", "Rishikesh", "Shillong", "Shimla", "Surat", "Thiruvananthapuram", "Udaipur",
    "Vadodara", "Varanasi", "Visakhapatnam",
)

/** Other names for the same place, mapped to the name the app uses ("Gurgaon" is in "Delhi-NCR"). */
private val ALIASES: Map<String, String> = buildMap {
    listOf("delhi", "new delhi", "delhi ncr", "delhi-ncr", "ncr", "gurgaon", "gurugram", "noida", "greater noida", "ghaziabad", "faridabad")
        .forEach { put(it, "Delhi-NCR") }
    listOf("mumbai", "bombay", "navi mumbai", "thane", "mumbai suburban").forEach { put(it, "Mumbai") }
    listOf("bengaluru", "bangalore", "bengaluru urban", "bangalore urban").forEach { put(it, "Bengaluru") }
    listOf("kolkata", "calcutta", "howrah").forEach { put(it, "Kolkata") }
    listOf("chennai", "madras").forEach { put(it, "Chennai") }
    listOf("pune", "pimpri-chinchwad", "pimpri chinchwad").forEach { put(it, "Pune") }
    listOf("hyderabad", "secunderabad", "cyberabad").forEach { put(it, "Hyderabad") }
    listOf("goa", "north goa", "south goa", "panaji", "panjim", "mapusa", "anjuna", "vagator", "margao").forEach { put(it, "Goa") }
    listOf("chandigarh", "mohali", "panchkula").forEach { put(it, "Chandigarh") }
    listOf("kochi", "cochin", "ernakulam").forEach { put(it, "Kochi") }
    listOf("mysuru", "mysore").forEach { put(it, "Mysuru") }
    listOf("mangaluru", "mangalore").forEach { put(it, "Mangaluru") }
    listOf("puducherry", "pondicherry").forEach { put(it, "Puducherry") }
    listOf("thiruvananthapuram", "trivandrum").forEach { put(it, "Thiruvananthapuram") }
    listOf("visakhapatnam", "vizag").forEach { put(it, "Visakhapatnam") }
    listOf("vadodara", "baroda").forEach { put(it, "Vadodara") }
    listOf("varanasi", "benares", "banaras").forEach { put(it, "Varanasi") }
}

/** The app's name for [raw] (a party's city or a place from the phone), so filters match across spellings. */
fun canonicalCity(raw: String): String {
    val key = raw.trim().lowercase()
    if (key.isEmpty()) return raw.trim()
    ALIASES[key]?.let { return it }
    return (POPULAR_CITIES + OTHER_CITIES).firstOrNull { it.equals(key, ignoreCase = true) } ?: raw.trim()
}

/** True when a party in [partyCity] belongs to the picked [selected] city (null = every city). */
fun cityMatches(selected: String?, partyCity: String): Boolean =
    selected == null || canonicalCity(partyCity).equals(selected, ignoreCase = true)

/** Parties per city, keyed by the app's city name. */
fun partyCounts(partyCities: List<String>): Map<String, Int> =
    partyCities.groupingBy { canonicalCity(it) }.eachCount()

/** The A to Z list: [OTHER_CITIES] plus any city with parties that isn't in the grid. */
fun otherCities(partyCities: List<String>): List<String> =
    (OTHER_CITIES + partyCities.map(::canonicalCity))
        .filter { it !in POPULAR_CITIES }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }

/** "1 party", "2 parties". */
fun partiesLabel(n: Int): String = if (n == 1) "1 party" else "$n parties"

/**
 * The city to use from a geocoded place: the locality first, then the district, then the state
 * (Goa resolves by state). Null when none is known.
 */
fun cityFromPlace(locality: String?, subAdminArea: String?, adminArea: String?): String? {
    val candidates = listOfNotNull(locality, subAdminArea, adminArea).map { it.trim() }.filter { it.isNotEmpty() }
    // Prefer a name the app knows (so "Gurugram" lands on Delhi-NCR even when the locality is a suburb).
    val known = (POPULAR_CITIES + OTHER_CITIES).map { it.lowercase() }.toSet()
    candidates.firstOrNull { canonicalCity(it).lowercase() in known }?.let { return canonicalCity(it) }
    return candidates.firstOrNull()?.let(::canonicalCity)
}

package com.ravers.app.features.planner

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Product
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.withPassGst
import com.ravers.app.features.party.canonicalCity
import com.ravers.app.services.PlannerCrew
import com.ravers.app.services.PlannerReply
import com.ravers.app.services.PlannerRequest
import com.ravers.app.services.PlannerResult
import com.ravers.app.services.PlannerServing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.hours

/**
 * The AI party planner, running entirely in the app. [IntentModel] reads what the message wants, [readSlots]
 * picks out the city, music, dates and budget, and this class ranks the real parties, shop items and crews
 * and writes the answer. It remembers the last answer, so "something cheaper" and "what about Pune" work.
 * It only ever names things from the lists it is given.
 */
class PlannerBrain(
    private val parties: () -> List<Event>,
    private val shop: () -> List<Product>,
    /** Open crews for a party, or null when they could not be loaded. */
    private val crews: suspend (partyId: String) -> List<PlannerCrew>?,
    private val now: () -> Instant = { Clock.System.now() },
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val work: CoroutineContext = Dispatchers.Default,
    /** The shortest time an answer takes, so the thinking motion can be seen. */
    private val pauseMs: Long = 0,
) : PlannerServing {
    private val model by lazy { IntentModel() }

    private class Memory(
        val intent: Intent,
        val slots: Slots,
        val parties: List<Event> = emptyList(),
        val products: List<Product> = emptyList(),
        val seen: Set<String> = emptySet(),
    )
    private var memory: Memory? = null

    override suspend fun ask(request: PlannerRequest): PlannerResult = withContext(work) {
        try {
            coroutineScope {
                val wait = launch { delay(pauseMs) }
                val reply = answer(request)
                wait.join()
                PlannerResult.Ok(reply)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlannerResult.Failed("Rave Bunny couldn't answer. Try again.")
        }
    }

    /** The lowest price someone pays to get in, GST included, as the party page shows it. */
    private val Event.entry: Int get() = withPassGst(fromPrice)

    private val Event.day: LocalDate get() = java.time.Instant.ofEpochMilli(date.toEpochMilliseconds()).atZone(zone).toLocalDate()

    private suspend fun answer(r: PlannerRequest): PlannerReply {
        val time = now()
        val today = java.time.Instant.ofEpochMilli(time.toEpochMilliseconds()).atZone(zone).toLocalDate()
        val live = parties().filter { (it.endsAt ?: (it.date + 8.hours)) > time }.sortedBy { it.date }
        val said = readSlots(r.message, live, today)
        val (guess, sure) = model.read(r.message)
        // Nothing recognisable, or a drugs guess without a drug in it, is not a reading.
        val read = if (!model.knows(r.message) || guess == Intent.Drugs && sure <= 0.9f) Intent.Other else guess
        val last = memory
        val text = " ${words(r.message).joinToString(" ")} "

        // Someone in trouble comes before anything the model thinks.
        if (read == Intent.Unwell && sure > 0.55f || URGENT.any { it in text }) return PlannerReply(
            "If someone is hurt, unwell or unsafe, call 112 now. At a party, tell the nearest security or staff member and stay with them.",
        )
        if (read == Intent.Drugs && sure > 0.9f || DRUGS.any { " $it " in text }) return PlannerReply(
            "I can't help with drugs. I can find you a party, an outfit or people to go with.", suggestions = FIRST,
        )

        val short = words(r.message).size <= 6
        val followUp = last != null && short && (said.cheaper || said.another || Regex("^ (and|what about|how about|aur|or) ").containsMatchIn(text))
        val facts = said.city != null || said.genres.isNotEmpty() || said.days != null
        val intent = when {
            said.kinds.isNotEmpty() && read != Intent.Night -> Intent.Outfit
            // Just a city, a genre or a date: "pune", "techno tomorrow".
            last == null && facts && words(r.message).size <= 2 -> Intent.Find
            followUp && (sure < 0.75f || read !in ASKS) -> last!!.intent
            read in setOf(Intent.Other, Intent.Help, Intent.Thanks) && facts && sure < 0.8f -> last?.intent ?: Intent.Find
            sure >= 0.34f -> read
            facts || said.party != null -> Intent.Find
            said.budget != null || said.warm -> Intent.Outfit
            else -> Intent.Other
        }
        // What was said earlier still counts until something new replaces it.
        val slots = if (last != null && (followUp || intent in setOf(Intent.Outfit, Intent.Crew, Intent.Details) && last.parties.isNotEmpty())) {
            said.copy(
                city = said.city ?: last.slots.city,
                genres = said.genres.ifEmpty { if (said.city != null && followUp) emptyList() else last.slots.genres },
                days = said.days ?: last.slots.days,
                budget = said.budget ?: last.slots.budget.takeIf { followUp && intent == last.intent },
                kinds = said.kinds.ifEmpty { if (followUp) last.slots.kinds else emptySet() },
            )
        } else said

        return when (intent) {
            Intent.Find -> find(live, slots, r, last.takeIf { followUp })
            Intent.Outfit -> outfit(live, slots, said, r, today, last, followUp)
            Intent.Crew -> crew(live, slots, said, r, last)
            Intent.Night -> night(live, slots, said, r, today, last.takeIf { followUp })
            Intent.Details -> details(live, slots, said, r, text, last)
            Intent.Thanks -> PlannerReply("Have a good one. I'm here if you want to plan another night.")
            Intent.Help -> PlannerReply("Hi, I'm Rave Bunny. Tell me your city, your music or a date and I'll find a party, something to wear and people to go with.", suggestions = FIRST)
            else -> PlannerReply("I only plan parties. Ask me what's on, what to wear or who to go with.", suggestions = FIRST)
        }
    }

    // ── Parties ──

    private class Pick(val parties: List<Event>, val line: String)

    /** Picks up to [max] parties and says honestly what had to give when nothing matched everything. */
    private fun pick(live: List<Event>, s: Slots, r: PlannerRequest, max: Int, skip: Set<String> = emptySet()): Pick {
        val city = s.city ?: r.city.takeIf { it.isNotBlank() }?.let(::canonicalCity)
        val from = live.filter { it.id !in skip }
        if (live.isEmpty()) return Pick(emptyList(), "There's nothing on the calendar right now. New parties show up in the Party tab.")
        if (from.isEmpty()) return Pick(emptyList(), "That's everything on the calendar for now.")
        fun Event.here() = city == null || canonicalCity(this.city).equals(city, ignoreCase = true)
        fun Event.music() = s.genres.isEmpty() || genres.any { g -> s.genres.any { it.equals(g, true) } }
        fun Event.then() = s.days == null || day in s.days
        fun Event.afford() = s.budget == null || entry <= s.budget
        val rank = compareByDescending<Event> { e -> e.genres.count { g -> r.genres.any { it.equals(g, true) } } }.thenBy { it.date }
        val order = if (s.cheaper) compareBy<Event> { it.fromPrice }.thenBy { it.date } else rank
        val what = s.genres.firstOrNull()?.let { "$it party" } ?: "party"
        val place = city?.let { " in $it" }.orEmpty()
        val date = s.days?.let { " ${it.label}" }.orEmpty()
        val money = s.budget?.let { " under ${Fmt.rupees(it)}" }.orEmpty()

        val all = from.filter { it.here() && it.music() && it.then() && it.afford() }.sortedWith(order)
        if (all.isNotEmpty()) {
            val top = all.first()
            val taste = s.genres.isEmpty() && top.genres.firstOrNull { g -> r.genres.any { it.equals(g, true) } } != null
            val lead = when {
                s.cheaper -> "${top.name} has the lowest entry$place, from ${Fmt.rupees(top.entry)}."
                all.size == 1 -> "There's one $what$place$date$money: ${top.name}, ${Fmt.dateBadge(top.date)}."
                taste -> "I'd go for ${top.name} on ${Fmt.dateBadge(top.date)}. It plays ${top.genres.first { g -> r.genres.any { it.equals(g, true) } }}, which you like."
                else -> "There are ${all.size} ${if (s.genres.isEmpty()) "parties" else "${s.genres.first()} parties"}$place$date$money. ${top.name} is first, on ${Fmt.dateBadge(top.date)}."
            }
            return Pick(all.take(max), lead)
        }
        val missing = "No $what$place$date$money."
        // Loosen one thing at a time: the date, then the music, then the price, then the city.
        val local = from.filter { it.here() }
        local.filter { it.music() && it.afford() }.minByOrNull { it.date }?.let { return Pick(listOf(it), "$missing The next one is ${it.name}, ${Fmt.dateBadge(it.date)}.") }
        local.filter { it.then() && it.afford() }.minByOrNull { it.date }?.let { return Pick(listOf(it), "$missing ${it.name} plays ${it.genres.firstOrNull() ?: "other music"} on ${Fmt.dateBadge(it.date)}.") }
        local.minByOrNull { it.date }?.let { return Pick(listOf(it), "$missing ${it.name} is on ${Fmt.dateBadge(it.date)}, from ${Fmt.rupees(it.entry)}.") }
        val near = from.filter { it.music() && it.then() }.ifEmpty { from.filter { it.music() } }.ifEmpty { from }
            .minWith(compareBy<Event> { city?.let { c -> kmBetween(c, it.city) } ?: 5000 }.thenBy { it.date })
        val close = city?.let { kmBetween(it, near.city) } != null
        return Pick(listOf(near), "$missing ${if (close) "The closest is" else "The next one is"} ${near.name} in ${canonicalCity(near.city)}, ${Fmt.dateBadge(near.date)}.")
    }

    private fun find(live: List<Event>, s: Slots, r: PlannerRequest, last: Memory?): PlannerReply {
        val named = s.party?.takeIf { canonicalWord(it) == null }
        val skip = if (s.another && last != null) last.seen else emptySet()
        val p = if (named != null) Pick(listOf(named), "${named.name} is on ${Fmt.dateBadge(named.date)} in ${canonicalCity(named.city)}.") else pick(live, s, r, 3, skip)
        memory = Memory(Intent.Find, s, p.parties.ifEmpty { last?.parties.orEmpty() }, seen = skip + p.parties.map { it.id })
        val chips = if (p.parties.isEmpty()) listOf("What do I wear?") else listOfNotNull("What do I wear?", "Find me a crew", "Something else".takeIf { live.size > skip.size + p.parties.size })
        return PlannerReply(p.line, p.parties.map { it.id }, suggestions = chips)
    }

    /** The city in a name like "Pune Party", which reads as a place more than a title. */
    private fun canonicalWord(e: Event): String? =
        words(e.name).let { w -> if (w.size == 2 && w[1] == "party") w[0].takeIf { canonicalCity(it).equals(canonicalCity(e.city), true) } else null }

    /** The party a question is about: named, then the last one shown, then the best pick. */
    private fun about(live: List<Event>, s: Slots, said: Slots, r: PlannerRequest, last: Memory?): Event? {
        val moved = said.city != null || said.genres.isNotEmpty() || said.days != null
        return s.party
            ?: last?.parties?.firstOrNull { p -> live.any { it.id == p.id } }?.takeIf { !moved }
            ?: pick(live, s, r, 1).parties.firstOrNull()
    }

    // ── Clothes ──

    private class Look(val items: List<Product>, val line: String)

    private fun look(s: Slots, party: Event?, genre: String?, city: String?, today: LocalDate, skip: Set<String> = emptySet(), under: Int? = null, named: Boolean = true): Look {
        // SIN-1 is filed under accessories but is not something to wear.
        val all = shop().filter { it.id != "sin-1" }.distinctBy { it.name }
        val month = (party?.day ?: today).monthValue
        val cold = s.warm || (month in setOf(11, 12, 1, 2) && city != null && canonicalCity(city) in COLD_CITIES)
        val items = all.filter { it.id !in skip && (under == null || it.price < under) }

        if (s.kinds.isNotEmpty()) {
            val kind = items.filter { it.category in s.kinds }.sortedBy { it.price }
            val fit = kind.filter { s.budget == null || it.price <= s.budget }
            if (fit.isNotEmpty()) return Look(fit.take(3), if (fit.size == 1) "This one is in the shop now." else "These are in the shop now, lowest price first.")
            if (kind.isNotEmpty()) return Look(kind.take(1), "Nothing under ${Fmt.rupees(s.budget ?: 0)}. The lowest is ${kind.first().name} at ${Fmt.rupees(kind.first().price)}.")
            if (all.none { it.category in s.kinds }) return Look(emptyList(), "The shop doesn't have that right now.")
        }
        val order = when {
            cold -> listOf("JACKETS", "HOODIES", "BOTTOMS", "HEADWEAR", "T-SHIRTS", "ACCESSORIES")
            genre == "Techno" || genre == "Industrial" || genre == "Melodic Techno" || genre == "Minimal" -> listOf("BOTTOMS", "T-SHIRTS", "ACCESSORIES", "HEADWEAR", "HOODIES", "JACKETS")
            genre == "Drum & Bass" || genre == "Bass" -> listOf("HOODIES", "BOTTOMS", "HEADWEAR", "T-SHIRTS", "ACCESSORIES", "JACKETS")
            else -> listOf("T-SHIRTS", "BOTTOMS", "HEADWEAR", "ACCESSORIES", "HOODIES", "JACKETS")
        }
        // One item per kind, three at most, and the whole look stays inside the budget.
        val out = mutableListOf<Product>()
        var total = 0
        for (kind in order) {
            if (out.size == 3) break
            if (kind == "HOODIES" && out.any { it.category == "JACKETS" }) continue
            val left = s.budget?.minus(total)
            val p = items.filter { it.category == kind && (left == null || it.price <= left) }.minByOrNull { it.price } ?: continue
            out += p
            total += p.price
        }
        if (out.isEmpty()) {
            val lowest = all.minByOrNull { it.price } ?: return Look(emptyList(), "The shop is empty right now.")
            return Look(listOf(lowest), if (s.budget != null) "Nothing fits ${Fmt.rupees(s.budget)}. The lowest price is ${lowest.name} at ${Fmt.rupees(lowest.price)}." else "${lowest.name} is the lowest price in the shop, at ${Fmt.rupees(lowest.price)}.")
        }
        val where = if (party != null && named) " for ${party.name}" else ""
        val why = when {
            cold && !s.warm -> "It gets cold in ${canonicalCity(city!!)} at this time of year, so start with a layer$where."
            cold -> "These will keep you warm$where."
            genre == "Techno" || genre == "Industrial" || genre == "Melodic Techno" || genre == "Minimal" -> "Keep it dark and easy to move in$where."
            genre == "Drum & Bass" || genre == "Bass" -> "Go loose$where. You'll be moving."
            else -> "Keep it light$where."
        }
        val sum = if (out.size > 1) " All ${if (out.size == 2) "two" else "three"} come to ${Fmt.rupees(total)}." else " ${out[0].name} is ${Fmt.rupees(total)}."
        return Look(out, why + sum)
    }

    private fun outfit(live: List<Event>, s: Slots, said: Slots, r: PlannerRequest, today: LocalDate, last: Memory?, followUp: Boolean): PlannerReply {
        // Only dress for a party that was named or just shown. Nothing is guessed.
        val party = said.party ?: last?.parties?.firstOrNull()?.takeIf { said.city == null && said.genres.isEmpty() }
        val before = last?.products.orEmpty()
        val cheaper = said.cheaper && followUp && before.isNotEmpty()
        val skip = if (said.another && followUp) last!!.seen else emptySet()
        val city = party?.city ?: said.city ?: r.city.takeIf { it.isNotBlank() }
        val kindless = if (said.cheaper && !cheaper && s.kinds.isEmpty()) s.copy(budget = s.budget ?: 5000) else s
        val l = look(
            if (cheaper && s.kinds.isEmpty()) s.copy(warm = false, budget = before.sumOf { it.price } - 1) else kindless,
            party, s.genres.firstOrNull() ?: party?.genres?.firstOrNull(), city.takeIf { !cheaper }, today, skip,
            under = if (cheaper && s.kinds.isNotEmpty()) before.minOf { it.price } else null,
        )
        memory = Memory(Intent.Outfit, s, listOfNotNull(party).ifEmpty { last?.parties.orEmpty() }, l.items, skip + l.items.map { it.id })
        return PlannerReply(l.line, productIds = l.items.map { it.id }, suggestions = listOfNotNull("Something cheaper".takeIf { l.items.isNotEmpty() }, "Something warm".takeIf { !s.warm }, if (party == null) "What's on near me?" else "Find me a crew"))
    }

    // ── Crews ──

    private suspend fun crewLine(party: Event, named: Boolean = true): Pair<List<PlannerCrew>, String> {
        val where = if (named) " for ${party.name}" else ""
        val open = crews(party.id)?.filter { it.members < it.maxMembers }
        return when {
            open == null -> emptyList<PlannerCrew>() to "I couldn't check crews just now. Tap Crews on the party to try again."
            open.isEmpty() -> emptyList<PlannerCrew>() to "No open crew$where yet. Tap Crews to start one."
            else -> open.take(3) to (if (open.size == 1) "One crew is open$where." else "${open.size} crews are open$where.")
        }
    }

    private suspend fun crew(live: List<Event>, s: Slots, said: Slots, r: PlannerRequest, last: Memory?): PlannerReply {
        val party = about(live, s, said, r, last) ?: return PlannerReply("Crews form around parties, and there's nothing on the calendar right now.")
        val (open, line) = crewLine(party)
        memory = Memory(Intent.Crew, s, listOf(party), seen = setOf(party.id))
        return PlannerReply(line, listOf(party.id), crews = open, suggestions = listOf("What do I wear?", "When does it start?"))
    }

    // ── The whole night ──

    private suspend fun night(live: List<Event>, s: Slots, said: Slots, r: PlannerRequest, today: LocalDate, last: Memory?): PlannerReply {
        val skip = if (said.another && last != null) last.seen else emptySet()
        // "Cheaper" keeps the party unless there is a lower entry price, and always lowers the outfit.
        val before = last?.products.orEmpty().sumOf { it.price }
        val cheaper = said.cheaper && before > 0
        val p = s.party?.let { Pick(listOf(it), "${it.name} is on ${Fmt.dateBadge(it.date)}.") } ?: pick(live, s.copy(budget = null), r, 1, skip)
        val party = p.parties.firstOrNull() ?: return PlannerReply(p.line, suggestions = listOf("What do I wear?"))
        val left = if (cheaper) before - 1 else s.budget?.let { (it - party.entry).coerceAtLeast(1) }
        val l = look(s.copy(budget = left), party, party.genres.firstOrNull(), party.city.takeIf { !cheaper }, today, named = false)
        val (open, crew) = crewLine(party, named = false)
        memory = Memory(Intent.Night, s, listOf(party), l.items, skip + party.id)
        return PlannerReply("${p.line} ${l.line} $crew", listOf(party.id), l.items.map { it.id }, open, listOf("When does it start?", "Something cheaper", "Something else"))
    }

    // ── Questions about one party ──

    private fun details(live: List<Event>, s: Slots, said: Slots, r: PlannerRequest, text: String, last: Memory?): PlannerReply {
        val e = about(live, s, said, r, last) ?: return PlannerReply("There's nothing on the calendar right now.")
        fun asks(vararg w: String) = w.any { " $it " in text }
        val start = Fmt.time(e.date)
        val place = listOf(e.venue, canonicalCity(e.city)).distinct().joinToString(", ")
        val price = if (e.fromPrice > 0) "Entry starts at ${Fmt.rupees(e.entry)}" else "The price isn't listed yet"
        val line = when {
            asks("playing", "dj", "djs", "lineup", "artist", "artists") ->
                if (e.lineup.isEmpty()) "The lineup for ${e.name} isn't announced yet." else "${e.name} has ${e.lineup.map { it.artist }.distinct().joinToString(", ")}."
            asks("price", "cost", "much", "fee", "ticket", "tickets", "pass", "passes", "vip", "kitne", "kitni") && !asks("baje") ->
                if (e.passes.isEmpty()) "$price for ${e.name}." else "${e.name}: ${e.passes.joinToString(", ") { "${it.name} ${Fmt.rupees(withPassGst(it.price))}" }}."
            asks("where", "venue", "address", "kahan", "kaha", "location") -> "${e.name} is at $place. The party page has the full address if the organiser has added it."
            asks("music", "genre", "genres") -> "${e.name} plays ${e.genres.joinToString(", ").ifEmpty { "music the organiser hasn't listed yet" }}."
            asks("when", "time", "start", "starts", "end", "ends", "late", "baje", "kab", "doors", "until") ->
                "${e.name} starts at $start on ${Fmt.dateBadge(e.date)}${e.endsAt?.let { " and ends at ${Fmt.time(it)}" }.orEmpty()}."
            else -> "${e.name} is on ${Fmt.dateBadge(e.date)} at $start, $place. $price."
        }
        memory = Memory(Intent.Details, s, listOf(e), seen = setOf(e.id))
        return PlannerReply(line, listOf(e.id), suggestions = listOf("What do I wear?", "Find me a crew"))
    }

    private companion object {
        val ASKS = setOf(Intent.Find, Intent.Outfit, Intent.Crew, Intent.Night, Intent.Details)
        val FIRST = listOf("What's on near me?", "Plan my whole night", "What do I wear?")
        val URGENT = listOf(" collapsed ", " fainted ", " unconscious ", " not breathing ", " cant breathe ", " overdose ", " overdosed ", " ambulance ", " spiked ", " behosh ", " suicide ", " kill myself ", " hurt myself ")
        val DRUGS = listOf("mdma", "ecstasy", "molly", "lsd", "cocaine", "ketamine", "ganja", "charas", "weed", "drugs", "meth", "mephedrone")
    }
}

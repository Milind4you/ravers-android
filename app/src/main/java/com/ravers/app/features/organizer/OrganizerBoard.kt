package com.ravers.app.features.organizer

import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.wallet.PartyPassRow
import com.ravers.app.core.wallet.PartyTotals
import kotlinx.datetime.Instant
import kotlin.time.Duration.Companion.hours

/*
 * The Organizer list as one board: each party once, with its takings (organizer_overview) and its page
 * (party_admin_list) joined by event id, sorted into Tonight, Upcoming, Drafts and Past.
 */

/** Where a party sits on the board. Declared in the order the sections show. */
enum class PartyPhase { Tonight, Upcoming, Draft, Past }

/** How long before the doors a party counts as tonight. */
private val TONIGHT_WINDOW = 18.hours

/** A party with no end time is treated as over this long after it starts. */
internal val DEFAULT_LENGTH = 12.hours

/** One party on the board. [eid] is set when it has wallet totals; [pageId] when the caller can edit its page. */
data class BoardParty(
    val key: String,
    val eid: Int?,
    val pageId: String?,
    val name: String,
    val startsAt: Instant?,
    val endsAt: Instant?,
    val venue: String?,
    val pageStatus: String?,
    val totals: PartyTotals?,
    val phase: PartyPhase,
)

private fun parse(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() }

/** Which section a party belongs in at [now]. Cancelled parties count as past; drafts stay drafts. */
fun partyPhase(pageStatus: String?, startsAt: Instant?, endsAt: Instant?, now: Instant): PartyPhase {
    if (pageStatus == "cancelled") return PartyPhase.Past
    if (pageStatus == "draft") return PartyPhase.Draft
    val start = startsAt ?: return PartyPhase.Upcoming
    val end = endsAt ?: (start + DEFAULT_LENGTH)
    return when {
        now > end -> PartyPhase.Past
        now >= start - TONIGHT_WINDOW -> PartyPhase.Tonight
        else -> PartyPhase.Upcoming
    }
}

/**
 * Joins [totals] and editable [pages] into one list, each party once, sorted by section and then by date
 * (soonest first, except Past, which shows the latest first).
 */
fun organizerBoard(totals: List<PartyTotals>, pages: List<PartyRow>, now: Instant): List<BoardParty> {
    val byRef = totals.associateBy { it.eventRef }
    val fromPages = pages.map { row ->
        val t = byRef[row.id]
        BoardParty(
            key = row.id,
            eid = t?.eid,
            pageId = row.id,
            name = row.name,
            startsAt = row.startsAt,
            endsAt = row.endsAt,
            venue = listOf(row.venue, row.city).filter { it.isNotBlank() }.distinct().joinToString(", ").ifBlank { null },
            pageStatus = row.status,
            totals = t,
            phase = partyPhase(row.status, row.startsAt, row.endsAt, now),
        )
    }
    val paged = pages.map { it.id }.toSet()
    val walletOnly = totals.filter { it.eventRef !in paged }.map { t ->
        val start = parse(t.startsAt)
        BoardParty(
            key = t.eventRef.ifBlank { "eid-${t.eid}" },
            eid = t.eid,
            pageId = null,
            name = t.name,
            startsAt = start,
            endsAt = null,
            venue = null,
            pageStatus = null,
            totals = t,
            phase = partyPhase(null, start, null, now),
        )
    }
    return (fromPages + walletOnly).sortedWith(
        compareBy<BoardParty> { it.phase.ordinal }
            .thenBy { p ->
                val t = p.startsAt?.toEpochMilliseconds() ?: Long.MAX_VALUE
                if (p.phase == PartyPhase.Past) -t else t
            }
            .thenBy { it.name },
    )
}

/** The chip on a board card. Published parties that are over read "Ended", never "Live". */
fun boardStatusLabel(p: BoardParty): String = when {
    p.pageStatus == "cancelled" -> "Cancelled"
    p.phase == PartyPhase.Draft -> "Draft"
    p.phase == PartyPhase.Past -> "Ended"
    p.phase == PartyPhase.Tonight -> "Tonight"
    else -> "Live"
}

/**
 * True while [p] is actually on at [now]: a tonight party past its start and before its end (or
 * [DEFAULT_LENGTH] after the start when it has no end). Only these get the red live dot on their tag;
 * a party that is merely published ("Live") or later tonight stays a muted tag.
 */
fun isOnNow(p: BoardParty, now: Instant): Boolean {
    if (p.phase != PartyPhase.Tonight || p.pageStatus == "cancelled") return false
    val start = p.startsAt ?: return false
    val end = p.endsAt ?: (start + DEFAULT_LENGTH)
    return now >= start && now <= end
}

/** Section titles, in board order. */
fun phaseTitle(phase: PartyPhase): String = when (phase) {
    PartyPhase.Tonight -> "Tonight"
    PartyPhase.Upcoming -> "Upcoming"
    PartyPhase.Draft -> "Drafts"
    PartyPhase.Past -> "Past"
}

/** One person who can run parties: a party admin somewhere, a party pass holder, or both. */
data class OrganizerPerson(
    val userId: String,
    val name: String?,
    val email: String?,
    /** Parties they are a current admin of, by name. */
    val adminOf: List<String>,
    /** Their latest party pass, if they were ever given one. */
    val pass: PartyPassRow?,
)

/** The label for a person: name, else email, else "Deleted account". */
fun personLabel(p: OrganizerPerson): String =
    p.name?.trim()?.takeIf { it.isNotEmpty() } ?: p.email?.trim()?.takeIf { it.isNotEmpty() } ?: "Deleted account"

/**
 * Everyone who can run parties, for the super admin: current party admins (from [totals]) and party pass holders
 * ([passes], newest first, so each person's first pass is their latest). Sorted by label.
 */
fun organizerPeople(totals: List<PartyTotals>, passes: List<PartyPassRow>): List<OrganizerPerson> {
    val people = LinkedHashMap<String, OrganizerPerson>()
    fun key(id: String) = id.lowercase()
    totals.forEach { party ->
        party.admins.filter { it.isPartyAdmin }.forEach { a ->
            val k = key(a.userId)
            val cur = people[k]
            people[k] = if (cur == null) {
                OrganizerPerson(a.userId, a.name, a.email, listOf(party.name), null)
            } else {
                cur.copy(
                    name = cur.name ?: a.name,
                    email = cur.email ?: a.email,
                    adminOf = (cur.adminOf + party.name).distinct(),
                )
            }
        }
    }
    passes.forEach { pass ->
        val k = key(pass.userId)
        val cur = people[k]
        people[k] = when {
            cur == null -> OrganizerPerson(pass.userId, pass.name, pass.email, emptyList(), pass)
            cur.pass == null -> cur.copy(name = cur.name ?: pass.name, email = cur.email ?: pass.email, pass = pass)
            else -> cur
        }
    }
    return people.values.sortedBy { personLabel(it).lowercase() }
}

package com.ravers.app.features.community

import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.RequestStatus
import com.ravers.app.core.model.Ride
import com.ravers.app.core.model.RideKind
import com.ravers.app.core.model.Topic
import com.ravers.app.features.organizer.DEFAULT_LENGTH
import kotlinx.datetime.Instant
import kotlin.time.Duration.Companion.hours

/** A party is upcoming until it ends: its real end when known, else the organizer board's default length. */
private fun isUpcoming(e: Event, now: Instant) = now <= partyEnd(e)

/** The party Community opens on: the soonest upcoming one with an active pass, else the soonest upcoming one. */
fun defaultParty(events: List<Event>, heldEventIds: Set<String>, now: Instant): Event? {
    val upcoming = events.filter { isUpcoming(it, now) }.sortedBy { it.date }
    return upcoming.firstOrNull { it.id in heldEventIds } ?: upcoming.firstOrNull()
}

/** Posts for a topic chip. Null is All, which also shows website posts tagged Artist or Travel. */
fun visiblePosts(posts: List<CommunityPost>, topic: Topic?): List<CommunityPost> =
    if (topic == null) posts else posts.filter { it.topic == topic }

enum class RideJoin { Ask, Pending, Accepted, Full, Closed, Mine }

fun rideJoinState(ride: Ride, now: Instant): RideJoin = when {
    ride.isMine -> RideJoin.Mine
    ride.myStatus == RequestStatus.Accepted -> RideJoin.Accepted
    ride.myStatus == RequestStatus.Pending -> RideJoin.Pending
    ride.status == "closed" || now >= ride.departAt -> RideJoin.Closed
    ride.seatsLeft == 0 -> RideJoin.Full
    else -> RideJoin.Ask
}

/** Open carpools and open travel rides. A full ride still counts; a closed or departed one does not. */
fun tileCounts(rides: List<Ride>, now: Instant): Pair<Int, Int> {
    val open = rides.filter { it.status != "closed" && now < it.departAt }
    return open.count { it.rideMode.kind == RideKind.Carpool } to open.count { it.rideMode.kind == RideKind.Travel }
}

private val INVITE = Regex("^[0-9A-F]{6}$")

/** Pulls a 6 character hex invite code out of a link or typed text, or null. */
fun parseInviteCode(raw: String): String? {
    val tail = raw.trim().substringAfterLast('/')
    val code = tail.filterNot { it.isWhitespace() }.uppercase()
    return code.takeIf { INVITE.matches(it) }
}

/** Posting, offering a ride and creating a group need a name and a photo. */
fun profileReady(displayName: String?, avatarPath: String?): Boolean =
    !displayName.isNullOrBlank() && !avatarPath.isNullOrBlank()

/** Upcoming parties for the picker: the ones you hold a pass for first, then the rest, each group by date. */
fun partyChoices(events: List<Event>, heldEventIds: Set<String>, now: Instant): List<Event> {
    val upcoming = events.filter { isUpcoming(it, now) }.sortedBy { it.date }
    return upcoming.filter { it.id in heldEventIds } + upcoming.filterNot { it.id in heldEventIds }
}

/** "now", "5m ago", "3h ago", "2d ago", then the date. A time in the future reads as "now". */
fun relativeTime(from: Instant, now: Instant): String {
    val minutes = (now - from).inWholeMinutes
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 24 * 60 -> "${minutes / 60}h ago"
        minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)}d ago"
        else -> com.ravers.app.core.util.Fmt.pattern(from, "d MMM")
    }
}

/** The party's real end when known, else its start plus the board's default length. */
fun partyEnd(e: Event): Instant = e.endsAt ?: (e.date + DEFAULT_LENGTH)

/** A ride may leave from one hour ago through the end of the party. */
fun departureAllowed(at: Instant, partyEnd: Instant, now: Instant): Boolean = at >= now - 1.hours && at <= partyEnd

/** Two hours before the party starts, moved into the allowed range. */
fun defaultDeparture(partyStart: Instant, partyEnd: Instant, now: Instant): Instant {
    val low = now - 1.hours
    val wanted = partyStart - 2.hours
    return when {
        wanted < low -> minOf(low, partyEnd)
        wanted > partyEnd -> partyEnd
        else -> wanted
    }
}

/** The deep link a friends group's QR and share text carry. */
fun groupInviteLink(code: String) = "raverse://group/$code"

/** The code inside a `raverse://group/<code>` link, or null for any other link. */
fun groupInviteFromLink(link: String?): String? {
    val raw = link?.trim() ?: return null
    if (!raw.startsWith("raverse://group/", ignoreCase = true)) return null
    return parseInviteCode(raw)
}

/** The message the Share action sends for an invite. */
fun groupShareText(partyName: String, code: String) =
    "Join my RAVERS group for $partyName: ${groupInviteLink(code)} (or enter code $code in Partner, Community)"

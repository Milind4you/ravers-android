package com.ravers.app.core.model

import kotlinx.datetime.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Board categories. [wire] is what the server stores; [label] is what people read. */
enum class Topic(val wire: String, val label: String) {
    General("general", "General"),
    Tickets("tickets", "Tickets"),
    Venue("venue", "Venue"),
    Pricing("pricing", "Pricing"),
    Artist("artist", "Artist"),
    Travel("travel", "Travel");

    companion object {
        /** Unknown values from other clients show as General. */
        fun fromWire(s: String?): Topic = entries.firstOrNull { it.wire == s } ?: General

        /** Topics the composer and filter chips offer. Artist and Travel only arrive from the website. */
        val chips: List<Topic> = listOf(General, Tickets, Venue, Pricing)
    }
}

enum class RideKind { Carpool, Travel }

enum class RideMode(val wire: String, val kind: RideKind) {
    Car("car", RideKind.Carpool),
    Bike("bike", RideKind.Carpool),
    Cab("cab", RideKind.Carpool),
    Train("train", RideKind.Travel),
    Bus("bus", RideKind.Travel),
    Flight("flight", RideKind.Travel);

    companion object {
        fun fromWire(s: String?): RideMode = entries.firstOrNull { it.wire == s } ?: Car
    }
}

enum class RequestStatus(val wire: String) {
    Pending("pending"),
    Accepted("accepted"),
    Declined("declined"),
    Cancelled("cancelled");

    companion object {
        fun fromWire(s: String?): RequestStatus? = entries.firstOrNull { it.wire == s }
    }
}

@Serializable
data class CommunityPerson(
    val id: String,
    val name: String = "Raver",
    @SerialName("avatar_path") val avatarPath: String? = null,
)

@Serializable
data class CommunityPost(
    val id: String,
    val kind: String = "discussion",
    @SerialName("party_id") val partyId: String? = null,
    @SerialName("party_name") val partyName: String? = null,
    val category: String = "general",
    val body: String,
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    val author: CommunityPerson,
    @SerialName("is_mine") val isMine: Boolean = false,
    val likes: Int = 0,
    val liked: Boolean = false,
) {
    val topic: Topic get() = Topic.fromWire(category)
}

@Serializable
data class Ride(
    val id: String,
    @SerialName("party_id") val partyId: String? = null,
    @SerialName("party_name") val partyName: String? = null,
    val mode: String,
    @SerialName("from_area") val fromArea: String,
    @SerialName("depart_at") @Serializable(with = SwiftDateSerializer::class) val departAt: Instant,
    val seats: Int,
    @SerialName("cost_share") val costShare: Int = 0,
    val note: String = "",
    val status: String = "open",
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    @SerialName("group_id") val groupId: String? = null,
    @SerialName("is_mine") val isMine: Boolean = false,
    val driver: CommunityPerson,
    val taken: Int = 0,
    val pending: Int = 0,
    @SerialName("my_request") val myRequest: String? = null,
) {
    val rideMode: RideMode get() = RideMode.fromWire(mode)
    val seatsLeft: Int get() = maxOf(0, seats - taken)
    val myStatus: RequestStatus? get() = RequestStatus.fromWire(myRequest)
}

@Serializable
data class RideRequest(
    @SerialName("rider_id") val riderId: String,
    val status: String = "pending",
    val note: String = "",
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    val rider: CommunityPerson,
)

@Serializable
data class RideCreated(
    val id: String,
    @SerialName("group_id") val groupId: String? = null,
)

@Serializable
data class GroupSummary(
    val id: String,
    val kind: String,
    val name: String,
    @SerialName("party_id") val partyId: String? = null,
    @SerialName("party_name") val partyName: String? = null,
    @SerialName("invite_code") val inviteCode: String? = null,
    @SerialName("is_open") val isOpen: Boolean = false,
    @SerialName("is_owner") val isOwner: Boolean = false,
    @SerialName("max_members") val maxMembers: Int = 30,
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    @SerialName("last_message_at") @Serializable(with = SwiftDateSerializer::class) val lastMessageAt: Instant? = null,
    val members: Int = 0,
    @SerialName("last_message") val lastMessage: String? = null,
)

@Serializable
data class GroupMember(
    val id: String,
    val name: String = "Raver",
    @SerialName("avatar_path") val avatarPath: String? = null,
    val role: String = "member",
)

@Serializable
data class CommunityGroup(
    val id: String,
    val kind: String,
    val name: String,
    @SerialName("party_id") val partyId: String? = null,
    @SerialName("party_name") val partyName: String? = null,
    @SerialName("invite_code") val inviteCode: String? = null,
    @SerialName("is_open") val isOpen: Boolean = false,
    @SerialName("is_owner") val isOwner: Boolean = false,
    @SerialName("max_members") val maxMembers: Int = 30,
    val members: List<GroupMember> = emptyList(),
)

@Serializable
data class GroupMessage(
    val id: String,
    val body: String? = null,
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    @SerialName("is_mine") val isMine: Boolean = false,
    val sender: CommunityPerson,
    val kind: String = "text",
    @SerialName("media_path") val mediaPath: String? = null,
    val sticker: String? = null,
    @SerialName("sent_at") @Serializable(with = SwiftDateSerializer::class) val sentAt: Instant? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
) {
    /** One line for lists: the text, or what kind of item it is. */
    val preview: String get() = groupItemPreview(kind, body.orEmpty(), sticker)
}

/** One line for lists and notifications. Same words as the iPhone app (SquadMessage.preview). */
fun groupItemPreview(kind: String, body: String, sticker: String?): String = when (kind) {
    "image" -> if (body.isEmpty()) "Photo" else "Photo · $body"
    "voice" -> "Voice note"
    "sticker" -> GroupSticker.find(sticker)?.spoken ?: "Sticker"
    "location" -> if (body.isEmpty()) "Location" else "Location · $body"
    else -> body
}

/** The built-in stickers. Ids travel between phones and to the server, so never rename one. Same list as iOS SquadSticker. */
data class GroupSticker(val id: String, val emoji: String, val caption: String) {
    /** "Meet here", for lists and TalkBack. */
    val spoken: String get() = caption.lowercase().replaceFirstChar { it.uppercase() }

    companion object {
        val all = listOf(
            GroupSticker("drop_fire", "🔥", "DROP!"),
            GroupSticker("meet_here", "📍", "MEET HERE"),
            GroupSticker("hydrate", "💧", "HYDRATE"),
            GroupSticker("bass", "🔊", "BASS"),
            GroupSticker("hands_up", "🙌", "HANDS UP"),
            GroupSticker("lost", "🫠", "I'M LOST"),
            GroupSticker("dancing", "💃", "DANCING"),
            GroupSticker("love_you", "❤️", "LOVE YOU"),
            GroupSticker("heading_out", "🚪", "HEADING OUT"),
            GroupSticker("at_bar", "🍹", "AT THE BAR"),
            GroupSticker("front_left", "🎧", "FRONT LEFT"),
            GroupSticker("need_break", "😮‍💨", "NEED A BREAK"),
            GroupSticker("ok_hand", "👌", "ALL GOOD"),
            GroupSticker("wait_for_me", "⏳", "WAIT FOR ME"),
            GroupSticker("low_battery", "🪫", "LOW BATTERY"),
            GroupSticker("cab_here", "🚕", "CAB'S HERE"),
        )

        fun find(id: String?): GroupSticker? = all.firstOrNull { it.id == id }
    }
}

@Serializable
data class SquadCreated(
    val id: String,
    @SerialName("invite_code") val inviteCode: String,
)

@Serializable
data class JoinedGroup(
    val id: String,
    val kind: String = "squad",
)

@Serializable
data class HiddenPost(
    val id: String,
    @SerialName("party_id") val partyId: String? = null,
    @SerialName("party_name") val partyName: String? = null,
    val kind: String = "discussion",
    val category: String = "general",
    val body: String,
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    val author: CommunityPerson,
    @SerialName("report_count") val reportCount: Int = 0,
    val reasons: List<String> = emptyList(),
)

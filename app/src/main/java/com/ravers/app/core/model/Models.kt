package com.ravers.app.core.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

// JSON field names deliberately match the Swift models' synthesized Codable keys,
// so rows written by the iOS app (jsonb product/event snapshots) decode here and
// vice versa.

/** A catalog item (merch or hardware). Product.swift */
@Serializable
data class Product(
    val id: String,
    val name: String,
    val category: String,
    /** In rupees. */
    val price: Int,
    val compareAtPrice: Int? = null,
    /** Unlocks Partner features when owned. */
    val isPartnerKey: Boolean,
    /** Asset name or remote URL. */
    val imageName: String,
    val description: String? = null,
    val sizes: List<String>? = null,
    val specs: List<String>? = null,
)

/** A ticket tier for an event (Phase 1, Phase 2, ...). Pass.swift */
@Serializable
data class Pass(
    val id: String,
    val name: String,
    val detail: String? = null,
    val price: Int,
    /** null = unlimited / not shown. */
    val remaining: Int? = null,
)

/** A party/event in the Party feed and its detail screen. Event.swift */
@Serializable
data class Event(
    val id: String,
    val name: String,
    val venue: String,
    val city: String,
    val distanceKm: Double? = null,
    @Serializable(with = SwiftDateSerializer::class) val date: Instant,
    val genres: List<String>,
    val fromPrice: Int,
    val imageName: String,
    val passes: List<Pass>,
    val startTimeText: String? = null,
    val endTimeText: String? = null,
    /** The real end of the party, when the server gave one. */
    val endsAt: Instant? = null,
    val lineup: List<LineupSlot> = emptyList(),
    val about: String? = null,
    val aboutTitle: String = "The room",
    val goingCount: Int? = null,
    val heldPass: HeldPass? = null,
    val chatPreview: ChatPreview? = null,
    /** The street address the organiser typed, or null until they add one. */
    val address: String? = null,
)

/**
 * Where the party is, for one line: the venue, then the city unless the venue already names it
 * (a party listed at venue "Mumbai" in city "Mumbai" reads "Mumbai", not "Mumbai, Mumbai").
 */
fun Event.place(separator: String = ", "): String {
    val v = venue.trim()
    val c = city.trim()
    return when {
        c.isEmpty() -> v
        v.isEmpty() -> c
        v.contains(c, ignoreCase = true) -> v
        else -> "$v$separator$c"
    }
}

@Serializable
data class LineupSlot(
    val time: String,
    val artist: String,
    val isHeadline: Boolean = false,
) {
    val id: String get() = "$time-$artist"
}

@Serializable
data class HeldPass(val tierName: String, val entries: Int, val code: String)

@Serializable
data class ChatPreview(val isOpen: Boolean, val lastSender: String, val lastMessage: String)

/** The signed-in user's profile. UserProfile.swift */
data class UserProfile(
    val id: String,
    val displayName: String,
    val handle: String,
    val email: String,
    val phone: String,
    val city: String,
    val memberSince: String,
    val avatarName: String,
    /** Primary photo (JPEG bytes). When set, it's used as the profile avatar. */
    val primaryPhoto: ByteArray? = null,
    val primaryPhotoPath: String? = null,
    /** Secondary photo. Both photos must be set to appear in discovery. */
    val secondaryPhoto: ByteArray? = null,
    val secondaryPhotoPath: String? = null,
    val isHostingRave: Boolean = false,
    val hostedRaveName: String = "",
    val hostedRaveDate: Instant = Clock.System.now(),
    val hostedRaveVenue: String = "",
    val hostedRaveDetails: String = "",
    val personality: String,
    val genres: List<String>,
    val venues: List<String>,
    val favoriteArtists: List<String>,
    val partiesCount: Int,
    val piecesOwned: Int,
    val crewCount: Int,
)

data class ProfilePreferences(
    val ghostMode: Boolean,
    val showMyArea: Boolean,
    val shareAttendance: Boolean,
    val notifyDrops: Boolean,
    val notifyPartyAlerts: Boolean,
    val notifySyncRequests: Boolean,
)

// region Vault / commerce (VaultStore.swift)

@Serializable
data class VaultItem(
    val id: String,
    val product: Product,
    val size: String? = null,
    val quantity: Int,
) {
    val total: Int get() = product.price * quantity

    companion object {
        fun key(productID: String, size: String?): String =
            "${productID.toByteArray(Charsets.UTF_8).size}:$productID:${size ?: ""}"
    }
}

@Serializable
data class ShippingAddress(
    val name: String,
    val phone: String,
    val line: String,
    val city: String,
    val pincode: String,
) {
    val oneLine: String get() = "$line, $city $pincode"
}

@Serializable
data class Order(
    val id: String,
    val items: List<VaultItem>,
    val total: Int,
    @SerialName("shipping_address") val address: ShippingAddress,
    @SerialName("payment_method") val paymentMethod: String,
    @SerialName("payment_status") val paymentStatus: String,
    @SerialName("placed_at") @Serializable(with = SwiftDateSerializer::class) val placedAt: Instant,
    val status: String,
    @SerialName("payment_method_id") val paymentMethodID: String? = null,
) {
    val paidWithTokens: Boolean get() = paymentMethod == "tokens"
    val paymentLabel: String get() = when (paymentMethod) { "card" -> "Card"; "tokens" -> "Rave Tokens"; else -> "UPI" }
    val isPaid: Boolean get() = paymentStatus == "paid" && status != "Cancelled"

    /** Partner membership starts when the order is saved, independently of payment collection. */
    val grantsPartnerAccess: Boolean
        get() = items.isNotEmpty() && status != "Cancelled" &&
            (paymentStatus == "pending" || paymentStatus == "paid")

    val statusLabel: String get() = if (paymentStatus == "pending") (if (PaymentMode.TEST) "Test payment" else "Payment pending") else status
}

@Serializable
data class Ticket(
    val id: String,
    val event: Event,
    val tier: Pass,
    val quantity: Int,
    val total: Int,
    @SerialName("payment_status") val paymentStatus: String,
    val status: String,
    @SerialName("booked_at") @Serializable(with = SwiftDateSerializer::class) val bookedAt: Instant,
    val code: String? = null,
    @SerialName("payment_method") val paymentMethod: String? = null,
    @SerialName("payment_method_id") val paymentMethodID: String? = null,
    /** When the door checked this pass in (status Used). */
    @SerialName("used_at") val usedAt: String? = null,
    /** GST paid on top of [total], set by the server. 0 on bookings made before GST was added. */
    val gst: Int = 0,
) {
    /** "ADMITS 3 PEOPLE": how many people this pass's QR lets in. */
    val admitsLabel: String get() = if (quantity == 1) "ADMITS 1 PERSON" else "ADMITS $quantity PEOPLE"
    val isPaid: Boolean get() = paymentStatus == "paid"
    /** Money was taken at some point. Anything else is an unfinished checkout, which the app never shows. */
    val wasPaid: Boolean get() = isPaid || paymentStatus == "refunded"
    /** What the door scans, or null until the pass is paid: the only source for a pass QR. */
    val qr: String? get() = if (isPaid) code ?: id else null
    val isActive: Boolean get() = isPaid && status == "Confirmed"
    val grantsEventChat: Boolean get() = paymentStatus == "paid" && (status == "Confirmed" || status == "Used")
    val statusLabel: String get() = status
    val paidWithTokens: Boolean get() = paymentMethod == "tokens"
}

// endregion

// region Payment preferences (PaymentMethod.swift)

/** Preferences, not a chargeable payment instrument. No PAN, CVV or UPI PIN is represented. */
@Serializable
data class PaymentMethod(
    val id: String,
    val kind: Kind,
    @SerialName("upi_id") val upiID: String? = null,
    @SerialName("cardholder_name") val cardholderName: String? = null,
    @SerialName("card_brand") val cardBrand: String? = null,
    @SerialName("card_last_four") val cardLastFour: String? = null,
    @SerialName("expiry_month") val expiryMonth: Int? = null,
    @SerialName("expiry_year") val expiryYear: Int? = null,
) {
    @Serializable
    enum class Kind {
        @SerialName("upi") UPI,
        @SerialName("card") CARD;

        val title: String get() = if (this == UPI) "UPI" else "Card"
        val raw: String get() = if (this == UPI) "upi" else "card"
    }

    val label: String
        get() = if (kind == Kind.UPI) upiID ?: "UPI" else "${cardBrand ?: "Card"} •••• ${cardLastFour ?: ""}"

    val detail: String
        get() = if (kind == Kind.UPI) "UPI preference"
        else "${cardholderName ?: ""} · ${"%02d".format(expiryMonth ?: 0)}/${expiryYear ?: 0} · Preference only"
}

// endregion

// region Social (MatchModels.swift)

@Serializable
data class RaverProfile(
    val id: String,
    val name: String,
    val age: Int,
    val distanceKm: Double,
    val imageName: String,
    val genres: List<String>,
    val artists: List<String>,
    val anthem: String,
    val bio: String,
    val city: String? = null,
) {
    /** Sample ravers use readable ids; real people are Supabase UUIDs. */
    val isDemo: Boolean get() = !isUuid(id)
}

@Serializable
data class PartnerMatch(
    val id: String,
    @SerialName("matched_at") @Serializable(with = SwiftDateSerializer::class) val matchedAt: Instant,
    @SerialName("chat_unlocks_at") @Serializable(with = SwiftDateSerializer::class) val chatUnlocksAt: Instant,
    val raver: RaverProfile,
)

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val raverID: String,
    val text: String,
    val isMine: Boolean,
    @Serializable(with = SwiftDateSerializer::class) val sentAt: Instant = Clock.System.now(),
)

/** A private, account-owned snapshot of simulated connections. */
@Serializable
data class SampleSocialHistory(
    val matches: List<PartnerMatch> = emptyList(),
    val messages: Map<String, List<ChatMessage>> = emptyMap(),
    val dismissedIDs: Set<String> = emptySet(),
)

@Serializable
data class SampleSocialSnapshot(val history: SampleSocialHistory, val revision: Int)

@Serializable
data class EventChatRoom(
    @SerialName("event_id") val eventID: String,
    @SerialName("event_name") val eventName: String,
    @SerialName("member_count") val memberCount: Int,
)

data class EventChatMessage(
    val id: String,
    val senderName: String,
    val text: String,
    val isMine: Boolean,
    val sentAt: Instant,
)

// endregion

// region Profile screen models (ProfileViewModel.swift)

data class UpcomingPass(
    val eventName: String,
    val dateText: String,
    val tier: String,
    val imageName: String,
    val code: String,
    val id: String = UUID.randomUUID().toString(),
)

data class PastEvent(val imageName: String, val name: String, val id: String = UUID.randomUUID().toString())

data class ProfileMenuItem(val icon: String, val title: String, val subtitle: String?, val badge: String?)

// endregion

private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

fun isUuid(value: String): Boolean = uuidRegex.matches(value)

/** Case-insensitive UUID comparison (Swift encodes UUIDs in upper case, Postgres in lower). */
fun sameUuid(a: String?, b: String?): Boolean = a != null && b != null && a.equals(b, ignoreCase = true)

/**
 * With the dummy gateway, checkout simulates payment and rows stay "pending" on the server. While [TEST]
 * is true the app presents those as test-paid (passes show their QR). GatewayConfigStore sets it true only
 * once the server's mode is known (cached or fetched) as dummy; until then, and with Cashfree, only a
 * confirmed payment counts. Compose state, so screens update when the mode arrives.
 */
object PaymentMode {
    var TEST: Boolean by mutableStateOf(false)
}

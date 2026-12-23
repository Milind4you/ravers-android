package com.ravers.app.core.wallet

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The signed-in user's wallet role from `public.wallet_role()`. Decided only on the server: the app uses it
 * to show or hide organizer UI, and every organizer RPC re-checks.
 */
enum class WalletRole {
    User, Admin, SuperAdmin;

    /** Admins and super admins see the Organizer screens. */
    val isOrganizer: Boolean get() = this != User

    companion object {
        /** `'super_admin' | 'admin' | 'user'`; anything else is a [User]. */
        fun parse(raw: String): WalletRole = when (raw) {
            "super_admin" -> SuperAdmin
            "admin" -> Admin
            else -> User
        }
    }
}

/**
 * `public.organizer_overview()`: the caller's parties (every party for a super admin), each with its
 * admins ranked by collected tokens. `{ok:false, code}` (`NOT_ADMIN`, `WALLET_DISABLED`, ...) on refusal.
 */
@Serializable
data class OrganizerOverview(
    val ok: Boolean,
    /** `'super_admin' | 'admin'` (see [WalletRole.parse]). */
    val role: String? = null,
    val parties: List<PartyTotals> = emptyList(),
    /** The caller holds an unused party pass (202611260018): they may create one party. */
    @SerialName("has_party_pass") val hasPartyPass: Boolean = false,
    val code: String? = null,
)

@Serializable
data class PartyTotals(
    val eid: Int,
    @SerialName("event_ref") val eventRef: String,
    val name: String,
    @SerialName("starts_at") val startsAt: String? = null,
    val status: String,
    val total: Long = 0,
    /** People checked in at the door so far (202611260022). */
    val admitted: Int = 0,
    /** People on paid passes of the party. */
    val expected: Int = 0,
    val admins: List<AdminTotal> = emptyList(),
    /** The caller may edit this party and see its sales (202612230038). */
    @SerialName("can_edit") val canEdit: Boolean = false,
    /** The caller may change this party's team and choose who can edit. */
    @SerialName("can_manage") val canManage: Boolean = false,
)

/**
 * One admin's takings at a party: a party admin, or someone else who took payments there (a removed party
 * admin, a super admin). [isPartyAdmin] is true only while they are a party admin of it (202611170008).
 * [email] is null when the account has been deleted.
 */
@Serializable
data class AdminTotal(
    @SerialName("user_id") val userId: String,
    val email: String? = null,
    val name: String? = null,
    val total: Long = 0,
    val receipts: Long = 0,
    @SerialName("last_at") val lastAt: String? = null,
    @SerialName("is_party_admin") val isPartyAdmin: Boolean = false,
    /** People this admin let in at the door. */
    @SerialName("checked_in") val checkedIn: Int = 0,
    /** Passes this admin scanned in. */
    @SerialName("check_ins") val checkIns: Int = 0,
    /** They may edit the party (202612230038). Always true for the organizer. */
    @SerialName("can_edit") val canEdit: Boolean = false,
    /** They asked to host the party or created it, and are on its team. */
    @SerialName("is_organizer") val isOrganizer: Boolean = false,
)

/** `public.party_member_edit_set(p_eid, p_user, p_can_edit)` arguments (super admins and the organizer). */
@Serializable
data class PartyEditSetRequest(
    @SerialName("p_eid") val eid: Int,
    @SerialName("p_user") val userId: String,
    @SerialName("p_can_edit") val canEdit: Boolean,
)

@Serializable
data class PartyEditSetReply(val ok: Boolean, val code: String? = null)

/** `public.party_admin_set(p_eid, p_email, p_add)` arguments (super admins and the organizer). */
@Serializable
data class PartyAdminSetRequest(
    @SerialName("p_eid") val eid: Int,
    @SerialName("p_email") val email: String,
    @SerialName("p_add") val add: Boolean,
)

/** `public.party_pass_set(p_email, p_enabled)` arguments (super admin only). */
@Serializable
data class PartyPassSetRequest(
    @SerialName("p_email") val email: String,
    @SerialName("p_enabled") val enabled: Boolean,
)

/** `public.party_passes_list()`: every one-time party pass, newest first (super admin only). */
@Serializable
data class PartyPassList(
    val ok: Boolean,
    val passes: List<PartyPassRow> = emptyList(),
    val code: String? = null,
)

enum class PassState { Unused, Used, Revoked }

/** One pass: given to [email] (null when the account is gone); used for [usedParty] or taken back. */
@Serializable
data class PartyPassRow(
    val id: String,
    @SerialName("user_id") val userId: String,
    val email: String? = null,
    val name: String? = null,
    @SerialName("granted_at") val grantedAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null,
    @SerialName("used_at") val usedAt: String? = null,
    @SerialName("used_party") val usedParty: String? = null,
    @SerialName("used_party_name") val usedPartyName: String? = null,
) {
    val state: PassState
        get() = when {
            usedAt != null -> PassState.Used
            revokedAt != null -> PassState.Revoked
            else -> PassState.Unused
        }
}

/** `public.payment_alerts()` (202612200035): payments something went wrong with, one each (super admin only). */
@Serializable
data class PaymentAlertList(
    val ok: Boolean,
    val alerts: List<PaymentAlert> = emptyList(),
    val code: String? = null,
)

/**
 * One payment. [kind] is what went wrong, [refund] what Cashfree said about sending it back (`refused` or
 * `cancelled`) and [retrying] whether the server will ask again. [amount] is in rupees; [paidAmount] is what came
 * in when that was something else, in [currency] (rupees when null). [items] is null once the pass or order is gone.
 */
@Serializable
data class PaymentAlert(
    val id: Long,
    val kind: String,
    /** `needs_you`, `on_its_way` (the server is sending it back), `returned` or `sorted` (a person did it). */
    val state: String,
    val refund: String? = null,
    val retrying: Boolean = false,
    /** `ticket`, `order` or `topup`. */
    val bought: String = "",
    val items: List<PaymentAlertItem>? = null,
    val party: String? = null,
    val amount: Long = 0,
    @SerialName("paid_amount") val paidAmount: Double? = null,
    val currency: String? = null,
    /** The order number in the Cashfree dashboard. */
    @SerialName("gateway_order_id") val gatewayOrderId: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    /** When it was returned or sorted. */
    @SerialName("closed_at") val closedAt: String? = null,
) {
    /** A state this app doesn't know needs a person too, so nothing is overlooked. */
    val needsYou: Boolean get() = state != "on_its_way" && state != "returned" && state != "sorted"
}

@Serializable
data class PaymentAlertItem(val name: String? = null, val size: String? = null, val quantity: Int = 1)

/** `public.payment_alert_set(p_id, p_sorted)` arguments (super admin only). */
@Serializable
data class PaymentAlertSetRequest(
    @SerialName("p_id") val id: Long,
    @SerialName("p_sorted") val sorted: Boolean,
)

/** `public.ticket_check_in(p_code, p_eid)` / `party_check_in_stats(p_eid)` replies (202611260021). */
@Serializable
data class CheckInReply(
    val ok: Boolean,
    val code: String? = null,
    @SerialName("ticket_id") val ticketId: String? = null,
    val quantity: Int? = null,
    val pass: String? = null,
    val holder: String? = null,
    @SerialName("used_at") val usedAt: String? = null,
    val party: String? = null,
    /** People checked in so far at the party. */
    val admitted: Int? = null,
    /** People on paid passes of the party. */
    val expected: Int? = null,
    val scans: Int? = null,
)

@Serializable
data class CheckInRequest(@SerialName("p_code") val code: String, @SerialName("p_eid") val eid: Int)

@Serializable
data class CheckInStatsRequest(@SerialName("p_eid") val eid: Int)

/** `public.party_sales(p_eid)` argument (202612150028). */
@Serializable
data class PartySalesRequest(@SerialName("p_eid") val eid: Int)

/**
 * `public.party_sales(p_eid)`: a party's ticket sales for its admins and super admins (202612150028). Amounts are
 * whole rupees. Sold = paid and Confirmed or Used; [pendingTickets] are unpaid holds under 30 minutes old.
 */
@Serializable
data class PartySales(
    val ok: Boolean,
    val code: String? = null,
    val orders: Int = 0,
    val tickets: Int = 0,
    val revenue: Long = 0,
    @SerialName("checked_in") val checkedIn: Int = 0,
    @SerialName("pending_tickets") val pendingTickets: Int = 0,
    @SerialName("refunded_tickets") val refundedTickets: Int = 0,
    @SerialName("refunded_amount") val refundedAmount: Long = 0,
    val tiers: List<SalesTier> = emptyList(),
    val days: List<SalesDay> = emptyList(),
    val recent: List<SalesOrder> = emptyList(),
)

/** One pass type. [capacity] and [price] are null for a pass that was sold and later removed from the page. */
@Serializable
data class SalesTier(
    val id: String,
    val name: String,
    val price: Int? = null,
    val capacity: Int? = null,
    val sold: Int = 0,
    val revenue: Long = 0,
    @SerialName("checked_in") val checkedIn: Int = 0,
    val held: Int = 0,
)

/** Sales on one day, India time (`day` is `yyyy-MM-dd`). */
@Serializable
data class SalesDay(val day: String, val tickets: Int = 0, val revenue: Long = 0, val orders: Int = 0)

/** A recent paid order. Buyers are never named. */
@Serializable
data class SalesOrder(val tier: String? = null, val quantity: Int = 0, val total: Long = 0, val at: String? = null, val used: Boolean = false)

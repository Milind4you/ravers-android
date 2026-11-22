package com.ravers.app.core.wallet

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Wire models for the wallet / till Edge Functions and get_wallet_flags (CONTRACT sections 2, 3 and 5).
 * Money is always integer tokens (Long); there are no floating-point fields anywhere.
 * Timestamps stay ISO-8601 strings as sent by Postgres (`2026-11-05T21:00:00+00:00`).
 */

/** The JSON configuration shared by every wallet request and response. */
val WalletJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = false
}

// ---------------------------------------------------------------------------------------------
// Flags: public.get_wallet_flags() (no `ok` key; `staff` includes closed events)
// ---------------------------------------------------------------------------------------------

@Serializable
data class WalletFlags(
    @SerialName("wallet_enabled") val walletEnabled: Boolean = false,
    val staff: List<StaffAssignment> = emptyList(),
    @SerialName("is_admin") val isAdmin: Boolean = false,
)

@Serializable
data class StaffAssignment(
    val eid: Long,
    @SerialName("event_ref") val eventRef: String,
    /** `staff`, `supervisor` or `organizer`. */
    val role: String,
    @SerialName("vendor_id") val vendorId: String? = null,
    @SerialName("event_name") val eventName: String? = null,
    /** `open` or `closed`. */
    @SerialName("event_status") val eventStatus: String = "open",
    /** Vendors this user may register a till for (their own vendor for role `staff`). */
    val vendors: List<VendorRef> = emptyList(),
) {
    val title: String get() = eventName ?: eventRef
    val isOpen: Boolean get() = eventStatus == "open"
}

@Serializable
data class VendorRef(val id: String, val name: String)

// ---------------------------------------------------------------------------------------------
// Error envelope
// ---------------------------------------------------------------------------------------------

@Serializable
data class ErrorEnvelope(
    val ok: Boolean = false,
    val code: String? = null,
    val message: String? = null,
    val status: String? = null,
)

// ---------------------------------------------------------------------------------------------
// wallet function
// ---------------------------------------------------------------------------------------------

/** POST /wallet/keys. `pop_sig` = b64 raw r||s over UTF-8 `RVRKEY1|<user_id>|<ts>`. */
@Serializable
data class KeyRegisterRequest(
    @SerialName("public_key") val publicKey: String,
    val platform: String = "android",
    val ts: Long,
    @SerialName("pop_sig") val popSig: String,
)

@Serializable
data class KeyRegisterResponse(
    val ok: Boolean = true,
    val kid: Long,
    @SerialName("wallet_id") val walletId: String,
    @SerialName("server_time_ms") val serverTimeMs: Long? = null,
)

/**
 * GET /wallet (get_wallet): one universal balance made of expiring [lots]. With no wallet yet:
 * wallet_id null, balance 0, no lots and empty history.
 */
@Serializable
data class WalletSnapshot(
    val ok: Boolean = true,
    @SerialName("wallet_id") val walletId: String? = null,
    /** `active` or `frozen`. */
    val status: String = "active",
    val balance: Long = 0,
    val lots: List<TokenLot> = emptyList(),
    @SerialName("next_expiry") val nextExpiry: NextExpiry? = null,
    val history: List<HistoryItem> = emptyList(),
    @SerialName("server_time_ms") val serverTimeMs: Long? = null,
    /**
     * The QR window from wallet.app_config (`qr_max_age_s` / `qr_max_future_s`), when the server
     * includes it. get_wallet doesn't today, so the reconciler falls back to the app_config defaults.
     */
    @SerialName("qr_max_age_s") val qrMaxAgeS: Long? = null,
    @SerialName("qr_max_future_s") val qrMaxFutureS: Long? = null,
) {
    val isFrozen: Boolean get() = status == "frozen"
}

/** One batch of tokens: `remaining` of `amount` is still spendable until `expires_at`. */
@Serializable
data class TokenLot(
    val id: String,
    val amount: Long,
    val remaining: Long,
    @SerialName("expires_at") val expiresAt: String,
)

/** The soonest-expiring tokens: `amount` of them expire at `expires_at`. */
@Serializable
data class NextExpiry(
    val amount: Long,
    @SerialName("expires_at") val expiresAt: String,
)

/**
 * One wallet history row. `type` is `topup`, `payment`, `reversal`, `expired`, `order` or `ticket`;
 * `id` is the topup / payment / reversal / ledger txn id. `eid` is null for rows with no event
 * (top-ups, expiries, orders, tickets); `label` names an order or ticket row. `payment` rows also carry the paying key's
 * (`kid`, `ctr`) (CONTRACT section 6); they are null on other row types and on servers that
 * predate section 6. Pending local payments are matched on (kid, ctr) when present.
 */
@Serializable
data class HistoryItem(
    val type: String,
    val id: String,
    val eid: Long? = null,
    val amount: Long,
    val at: String,
    @SerialName("vendor_name") val vendorName: String? = null,
    val label: String? = null,
    val kid: Long? = null,
    val ctr: Long? = null,
) {
    /** A charge of one of this wallet's Pay QRs: at a till ("payment") or by a RAVERS.IN admin ("admin_receipt"). */
    val isQrCharge: Boolean get() = type == "payment" || type == "admin_receipt"
}

/** GET /wallet/events (open_events). */
@Serializable
data class OpenEventsResponse(
    val ok: Boolean = true,
    val events: List<OpenEvent> = emptyList(),
)

@Serializable
data class OpenEvent(
    val eid: Long,
    @SerialName("event_ref") val eventRef: String,
    val name: String,
    @SerialName("starts_at") val startsAt: String,
    @SerialName("ends_at") val endsAt: String,
)

/** POST /wallet/topups. */
@Serializable
data class TopupRequest(val amount: Long, val phone: String? = null)

/** Body of the checkout pay routes (`phone` only when the user just typed it; nulls are omitted). */
@Serializable
data class PayRequest(val phone: String? = null)

/** GET /wallet/config. `gateway_mode` is `dummy`, `cashfree_sandbox`, `cashfree_production` or null (none). */
@Serializable
data class GatewayConfigResponse(
    @SerialName("gateway_mode") val gatewayMode: String? = null,
    @SerialName("token_loads_enabled") val tokenLoadsEnabled: Boolean = false,
)

/** POST /checkout/{gateway_order_id}/confirm: the server's word on a gateway payment. */
@Serializable
data class GatewayConfirmResponse(
    /** `paid`, `pending` or `failed`. */
    val status: String,
    val code: String? = null,
    val balance: Long? = null,
)

@Serializable
data class TopupResponse(
    val ok: Boolean = true,
    @SerialName("topup_id") val topupId: String,
    val gateway: String = "dummy",
    val checkout: TopupCheckout? = null,
)

@Serializable
data class TopupCheckout(
    val type: String,
    @SerialName("order_id") val orderId: String,
)

/** POST /wallet/topups/{id}/complete. `status` is `credited` or `already_credited`. */
@Serializable
data class TopupCompleteResponse(
    val ok: Boolean = true,
    val status: String,
    val balance: Long,
)

// ---------------------------------------------------------------------------------------------
// Admin Receive Tokens: POST /wallet/admin/receive, GET /wallet/admin/receipts (admins only)
// ---------------------------------------------------------------------------------------------

@Serializable
data class AdminReceiveRequest(
    val qr: String,
    val amount: Long,
    @SerialName("order_id") val orderId: String,
    /** The party (wallet event id) the tokens are taken for; the caller must be its admin or a super admin. */
    val eid: Int,
) {
    /** Never log the QR string. */
    override fun toString(): String = "AdminReceiveRequest(amount=$amount, orderId=$orderId, eid=$eid)"
}

/** 200 reply: `status` APPROVED (receipt_id, amount, replay) or DECLINED (code, message). */
@Serializable
data class AdminReceiveResponse(
    val ok: Boolean = true,
    val status: String,
    @SerialName("receipt_id") val receiptId: String? = null,
    val amount: Long? = null,
    val replay: Boolean = false,
    val code: String? = null,
    val message: String? = null,
)

@Serializable
data class AdminReceipt(
    val id: String,
    val amount: Long,
    @SerialName("order_id") val orderId: String? = null,
    @SerialName("accepted_at") val acceptedAt: String,
)

@Serializable
data class AdminReceiptsResponse(
    val ok: Boolean = true,
    val receipts: List<AdminReceipt> = emptyList(),
)

// ---------------------------------------------------------------------------------------------
// till function
// ---------------------------------------------------------------------------------------------

/** POST /tills/register. pop over `RVRTILL1|<user_id>|<device_id>|<ts>` with the till key. */
@Serializable
data class TillRegisterRequest(
    val eid: Long,
    @SerialName("vendor_id") val vendorId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("public_key") val publicKey: String,
    val ts: Long,
    @SerialName("pop_sig") val popSig: String,
)

@Serializable
data class TillRegisterResponse(
    val ok: Boolean = true,
    @SerialName("till_id") val tillId: String,
    @SerialName("server_time_ms") val serverTimeMs: Long? = null,
)

/** GET /tills/sync (till_sync). */
@Serializable
data class TillSyncResponse(
    val ok: Boolean = true,
    val till: TillInfo,
    val event: TillEvent,
    val menu: List<MenuItem> = emptyList(),
    /** `staff`, `supervisor` or `organizer`. */
    val role: String,
    @SerialName("server_time_ms") val serverTimeMs: Long? = null,
)

@Serializable
data class TillInfo(
    val id: String,
    val eid: Long,
    @SerialName("vendor_id") val vendorId: String,
    @SerialName("vendor_name") val vendorName: String? = null,
    @SerialName("organizer_id") val organizerId: String? = null,
)

@Serializable
data class TillEvent(
    val eid: Long,
    val name: String,
    @SerialName("ends_at") val endsAt: String,
    val status: String,
)

@Serializable
data class MenuItem(
    val id: String,
    val name: String,
    val price: Long,
)

/** POST /payments/redeem. order_id is 1..64 chars of `[A-Za-z0-9_-]`. */
@Serializable
data class RedeemRequest(
    val qr: String,
    @SerialName("order_total") val orderTotal: Long,
    @SerialName("order_id") val orderId: String,
) {
    /** Never prints the QR string. */
    override fun toString(): String = "RedeemRequest(orderTotal=$orderTotal, orderId=$orderId)"
}

/**
 * Redeem replies with HTTP 200 for both outcomes:
 * `{"ok":true,"status":"APPROVED",payment_id,amount,balance,replay}` or
 * `{"ok":true,"status":"DECLINED",code,message}`.
 */
@Serializable
data class RedeemResponse(
    val ok: Boolean = true,
    val status: String,
    @SerialName("payment_id") val paymentId: String? = null,
    val amount: Long? = null,
    val balance: Long? = null,
    val replay: Boolean = false,
    val code: String? = null,
    val message: String? = null,
)

/** GET /tills/payments?limit=N (till_payments). wallet_id only for supervisor/organizer roles. */
@Serializable
data class TillPaymentsResponse(
    val ok: Boolean = true,
    val payments: List<TillPayment> = emptyList(),
)

@Serializable
data class TillPayment(
    @SerialName("payment_id") val paymentId: String,
    @SerialName("order_id") val orderId: String,
    val amount: Long,
    @SerialName("accepted_at") val acceptedAt: String,
    /** `posted` or `reversed`. */
    val status: String,
    @SerialName("wallet_id") val walletId: String? = null,
)

/** POST /payments/{id}/refund. */
@Serializable
data class RefundRequest(
    @SerialName("supervisor_pin") val supervisorPin: String,
    val reason: String,
) {
    override fun toString(): String = "RefundRequest(reason=$reason)"
}

@Serializable
data class RefundResponse(
    val ok: Boolean = true,
    @SerialName("payment_id") val paymentId: String,
    val status: String,
    val balance: Long,
)

/** POST /wallets/{id}/freeze and /unfreeze. */
@Serializable
data class FreezeRequest(val reason: String)

@Serializable
data class FreezeResponse(
    val ok: Boolean = true,
    /** `frozen` or `active`. */
    val status: String,
)

/** GET /events/{eid}/settlement. fee = floor(net_collected * bps / 10000). */
@Serializable
data class SettlementResponse(
    val ok: Boolean = true,
    val eid: Long,
    @SerialName("fee_bps") val feeBps: Long,
    val organizers: List<OrganizerSettlement> = emptyList(),
    val totals: SettlementTotals,
    @SerialName("forfeited_total") val forfeitedTotal: Long,
)

@Serializable
data class OrganizerSettlement(
    @SerialName("organizer_id") val organizerId: String,
    val name: String,
    val gross: Long,
    val reversed: Long,
    @SerialName("net_collected") val netCollected: Long,
    val fee: Long,
    val payable: Long,
    val payments: Long,
)

@Serializable
data class SettlementTotals(
    val gross: Long,
    val reversed: Long,
    @SerialName("net_collected") val netCollected: Long,
    val fee: Long,
    val payable: Long,
    val payments: Long,
)

/** POST /events/{eid}/close. */
@Serializable
data class CloseEventRequest(val force: Boolean? = null)

@Serializable
data class CloseEventResponse(
    val ok: Boolean = true,
    @SerialName("purses_closed") val pursesClosed: Long,
    @SerialName("forfeited_total") val forfeitedTotal: Long,
    @SerialName("already_closed") val alreadyClosed: Boolean = false,
)

/**
 * Reply of the token-checkout RPCs `spend_tokens_for_order` / `spend_tokens_for_ticket`:
 * `{ok:true, balance, paid_at, replay}` or `{ok:false, code}` (NOT_FOUND | PRICE_MISMATCH |
 * INSUFFICIENT_FUNDS | FROZEN | BAD_REQUEST). Unknown keys (`paid_at`, `replay`) are ignored.
 */
@Serializable
data class SpendResult(
    val ok: Boolean,
    val balance: Long? = null,
    val code: String? = null,
)

// ---------------------------------------------------------------------------------------------
// Results
// ---------------------------------------------------------------------------------------------

enum class FailureKind { Network, Auth, Server }

/**
 * Outcome of a wallet / till call (other than redeem, see [RedeemOutcome]).
 * - [Approved]: `ok:true`.
 * - [Declined]: a business decline or error envelope `{ok:false, code, message}` (4xx, incl. 403 WALLET_DISABLED).
 * - [Failure]: no usable answer: network (I/O, timeout, pin mismatch), auth (401 / no session) or server (5xx, bad body).
 */
sealed interface WalletResult<out T> {
    data class Approved<T>(val value: T) : WalletResult<T>
    data class Declined(val code: String, val message: String? = null, val httpStatus: Int = 0) : WalletResult<Nothing>
    data class Failure(val kind: FailureKind, val detail: String? = null, val httpStatus: Int? = null) : WalletResult<Nothing>

    val valueOrNull: T? get() = (this as? Approved<T>)?.value
}

/** Redeem outcome. [NoConnection] means the till could not reach the server: payment not taken. */
sealed interface RedeemOutcome {
    data class Approved(val paymentId: String, val amount: Long, val balance: Long, val replay: Boolean) : RedeemOutcome
    data class Declined(val code: String, val message: String?) : RedeemOutcome
    data object NoConnection : RedeemOutcome
    data class Failure(val kind: FailureKind, val detail: String? = null, val httpStatus: Int? = null) : RedeemOutcome
}

/** Thrown when the payer's Keystore key was permanently invalidated (new biometrics, lock screen removed). */
class WalletKeyInvalidatedException(cause: Throwable? = null) :
    Exception("The wallet key was invalidated; it must be deleted and registered again.", cause)

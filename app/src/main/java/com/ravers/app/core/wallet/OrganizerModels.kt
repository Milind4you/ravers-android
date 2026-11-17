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
    val admins: List<AdminTotal> = emptyList(),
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
)

/** `public.party_admin_set(p_eid, p_email, p_add)` arguments (super admin only). */
@Serializable
data class PartyAdminSetRequest(
    @SerialName("p_eid") val eid: Int,
    @SerialName("p_email") val email: String,
    @SerialName("p_add") val add: Boolean,
)

package com.ravers.app.services

import com.ravers.app.core.wallet.CheckInReply
import com.ravers.app.core.wallet.CheckInRequest
import com.ravers.app.core.wallet.CheckInStatsRequest
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyAdminSetRequest
import com.ravers.app.core.wallet.PartyEditSetReply
import com.ravers.app.core.wallet.PartyEditSetRequest
import com.ravers.app.core.wallet.PartyPassList
import com.ravers.app.core.wallet.PartyPassSetRequest
import com.ravers.app.core.wallet.PartySales
import com.ravers.app.core.wallet.PartySalesRequest
import com.ravers.app.core.wallet.PaymentAlertList
import com.ravers.app.core.wallet.PaymentAlertSetRequest
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc

/**
 * Organizer data for admins and super admins, through PostgREST RPCs called as the signed-in user (the server
 * decides what each caller may see or change). `{ok:false, code}` replies come back as
 * [WalletResult.Approved] with `ok = false`; transport and auth problems are [WalletResult.Failure].
 */
interface OrganizerServicing {
    /** `public.organizer_overview()`: the caller's parties with their admins' totals. */
    suspend fun overview(): WalletResult<OrganizerOverview>

    /** `public.party_admin_set(p_eid, p_email, p_add)` (super admins and the organizer): add or remove a team member. */
    suspend fun setPartyAdmin(eid: Int, email: String, add: Boolean): WalletResult<SpendResult>

    /** `public.party_member_edit_set(p_eid, p_user, p_can_edit)` (super admins and the organizer): who can edit. */
    suspend fun setMemberCanEdit(eid: Int, userId: String, on: Boolean): WalletResult<PartyEditSetReply> =
        WalletResult.Approved(PartyEditSetReply(ok = false, code = "NOT_ADMIN"))

    /** `public.party_passes_list()` (super admin only): every one-time party pass. */
    suspend fun passes(): WalletResult<PartyPassList>

    /** `public.party_pass_set(p_email, p_enabled)` (super admin only): give or take back a party pass. */
    suspend fun setPass(email: String, enabled: Boolean): WalletResult<SpendResult>

    /** `public.ticket_check_in(p_code, p_eid)`: checks a guest's pass in at party [eid] (once). */
    suspend fun checkIn(code: String, eid: Int): WalletResult<CheckInReply> =
        WalletResult.Approved(CheckInReply(ok = false, code = "NOT_ADMIN"))

    /** `public.party_check_in_stats(p_eid)`: people checked in / expected at party [eid]. */
    suspend fun checkInStats(eid: Int): WalletResult<CheckInReply> =
        WalletResult.Approved(CheckInReply(ok = false, code = "NOT_ADMIN"))

    /** `public.party_sales(p_eid)`: ticket sales at party [eid] by pass type and by day. */
    suspend fun partySales(eid: Int): WalletResult<PartySales> =
        WalletResult.Approved(PartySales(ok = false, code = "NOT_ADMIN"))

    /** `public.payment_alerts()` (super admin only): payments something went wrong with. */
    suspend fun paymentAlerts(): WalletResult<PaymentAlertList> =
        WalletResult.Approved(PaymentAlertList(ok = false, code = "NOT_ADMIN"))

    /** `public.payment_alert_set(p_id, p_sorted)` (super admin only): mark a payment as sorted, or undo that. */
    suspend fun setPaymentAlert(id: Long, sorted: Boolean): WalletResult<SpendResult> =
        WalletResult.Approved(SpendResult(ok = false, code = "NOT_ADMIN"))
}

class OrganizerService(private val expectedUserID: String? = null) : OrganizerServicing {

    override suspend fun overview(): WalletResult<OrganizerOverview> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("organizer_overview").data
        WalletJson.decodeFromString(OrganizerOverview.serializer(), body)
    }

    override suspend fun setPartyAdmin(eid: Int, email: String, add: Boolean): WalletResult<SpendResult> =
        walletRpcResult(TAG) {
            val (client, _) = verifiedClient(expectedUserID)
            val body = client.postgrest.rpc("party_admin_set", PartyAdminSetRequest(eid, email, add)).data
            WalletJson.decodeFromString(SpendResult.serializer(), body)
        }

    override suspend fun setMemberCanEdit(eid: Int, userId: String, on: Boolean): WalletResult<PartyEditSetReply> =
        walletRpcResult(TAG) {
            val (client, _) = verifiedClient(expectedUserID)
            val body = client.postgrest.rpc("party_member_edit_set", PartyEditSetRequest(eid, userId, on)).data
            WalletJson.decodeFromString(PartyEditSetReply.serializer(), body)
        }

    override suspend fun passes(): WalletResult<PartyPassList> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("party_passes_list").data
        WalletJson.decodeFromString(PartyPassList.serializer(), body)
    }

    override suspend fun setPass(email: String, enabled: Boolean): WalletResult<SpendResult> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("party_pass_set", PartyPassSetRequest(email, enabled)).data
        WalletJson.decodeFromString(SpendResult.serializer(), body)
    }

    override suspend fun checkIn(code: String, eid: Int): WalletResult<CheckInReply> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("ticket_check_in", CheckInRequest(code, eid)).data
        WalletJson.decodeFromString(CheckInReply.serializer(), body)
    }

    override suspend fun checkInStats(eid: Int): WalletResult<CheckInReply> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("party_check_in_stats", CheckInStatsRequest(eid)).data
        WalletJson.decodeFromString(CheckInReply.serializer(), body)
    }

    override suspend fun partySales(eid: Int): WalletResult<PartySales> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("party_sales", PartySalesRequest(eid)).data
        WalletJson.decodeFromString(PartySales.serializer(), body)
    }

    override suspend fun paymentAlerts(): WalletResult<PaymentAlertList> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("payment_alerts").data
        WalletJson.decodeFromString(PaymentAlertList.serializer(), body)
    }

    override suspend fun setPaymentAlert(id: Long, sorted: Boolean): WalletResult<SpendResult> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val body = client.postgrest.rpc("payment_alert_set", PaymentAlertSetRequest(id, sorted)).data
        WalletJson.decodeFromString(SpendResult.serializer(), body)
    }

    private companion object {
        const val TAG = "OrganizerService"
    }
}

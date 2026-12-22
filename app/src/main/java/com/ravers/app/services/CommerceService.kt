package com.ravers.app.services

import android.util.Log
import com.ravers.app.BuildConfig
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.ShippingAddress
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.model.sameUuid
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.features.party.PartyBookingMessages
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Order as SortOrder
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException

interface CommerceServicing {
    /** `partner_open()`: Partner is open to everyone signed in, without a purchase (testing). */
    suspend fun partnerOpen(): Boolean = false
    suspend fun fetchCart(): List<VaultItem>
    suspend fun fetchOrders(): List<Order>
    suspend fun fetchTickets(): List<Ticket>
    suspend fun saveCartItem(item: VaultItem)
    suspend fun deleteCartItem(id: String)
    suspend fun placeOrder(
        id: String, items: List<VaultItem>, address: ShippingAddress,
        paymentMethod: String, fromVault: Boolean, paymentMethodID: String?,
    ): Order
    /** `book_ticket`: saves the caller's booking of [quantity] passes of [tier] (1–20). */
    suspend fun bookTicket(id: String, event: Event, tier: Pass, quantity: Int): Ticket
}

/**
 * Pays an existing order or ticket with Rave Tokens through the token-checkout RPCs
 * `spend_tokens_for_order` / `spend_tokens_for_ticket` (called as the signed-in user).
 * `{ok:false, code}` replies come back as an [WalletResult.Approved] [SpendResult] with `ok = false`;
 * transport problems are [WalletResult.Failure].
 */
interface TokenSpending {
    suspend fun spendTokensForOrder(orderId: String): WalletResult<SpendResult>
    suspend fun spendTokensForTicket(ticketId: String): WalletResult<SpendResult>
}

/**
 * The signed-in user's wallet role from `public.wallet_role()` ('super_admin' | 'admin' | 'user'), called as
 * that user (see [com.ravers.app.core.wallet.WalletRole.parse]). The app only shows organizer UI for admins and
 * super admins; the server re-checks on every admin call.
 */
interface WalletRoles {
    suspend fun walletRole(): WalletResult<String>

    /** No role source: every caller is a user (tests, and stores built without one). */
    object None : WalletRoles {
        override suspend fun walletRole(): WalletResult<String> = WalletResult.Approved("user")
    }
}

class CommerceException(message: String) : Exception(message) {
    companion object {
        const val CONNECT_FAILED = "Couldn't connect. Check your internet connection and try again."
        fun notAuthenticated() = CommerceException("Sign in again before updating your Vault or placing a booking.")
        fun busy() = CommerceException("Your Vault is updating. Please try again in a moment.")
        fun invalidItems() = CommerceException("Check the selected items and quantities, then try again.")
        fun unavailable() = CommerceException("We couldn't save your request. Please try again later.")
    }
}

/**
 * Stores purchase requests; only a trusted payment backend can mark them paid.
 * Card numbers, expiry dates and UPI addresses are never sent to these tables.
 */
class CommerceService(private val expectedUserID: String? = null) : CommerceServicing, TokenSpending, WalletRoles {

    private suspend fun authenticatedClient(): Pair<SupabaseClient, String> = verifiedClient(expectedUserID)

    private fun checkOwner(userID: String, client: SupabaseClient) {
        if (client.auth.currentUserOrNull()?.id != userID) throw CommerceException.notAuthenticated()
    }

    override suspend fun fetchCart(): List<VaultItem> = guarded {
        val (client, userID) = authenticatedClient()
        val rows = client.from("vault_items").select {
            filter { eq("user_id", userID) }
            order("created_at", SortOrder.ASCENDING)
        }.decodeList<CartRow>()
        checkOwner(userID, client)
        rows.map { it.item }
    }

    override suspend fun fetchOrders(): List<Order> = guarded {
        val (client, userID) = authenticatedClient()
        val orders = client.from("orders").select {
            filter { eq("user_id", userID) }
            order("placed_at", SortOrder.DESCENDING)
        }.decodeList<Order>()
        checkOwner(userID, client)
        orders
    }

    override suspend fun fetchTickets(): List<Ticket> = guarded {
        val (client, userID) = authenticatedClient()
        // Unpaid bookings are unfinished checkouts: never sent to the phone's pass list.
        val tickets = client.from("tickets").select {
            filter {
                eq("user_id", userID)
                isIn("payment_status", listOf("paid", "refunded"))
            }
            order("booked_at", SortOrder.DESCENDING)
        }.decodeList<Ticket>()
        checkOwner(userID, client)
        tickets
    }

    override suspend fun saveCartItem(item: VaultItem) = guarded {
        val (client, userID) = authenticatedClient()
        client.from("vault_items").upsert(CartRow(userID, item.id, item.product, item.size, item.quantity)) {
            onConflict = "user_id,id"
        }
        checkOwner(userID, client)
    }

    override suspend fun deleteCartItem(id: String) = guarded {
        val (client, userID) = authenticatedClient()
        client.from("vault_items").delete {
            filter {
                eq("user_id", userID)
                eq("id", id)
            }
        }
        checkOwner(userID, client)
    }

    override suspend fun placeOrder(
        id: String, items: List<VaultItem>, address: ShippingAddress,
        paymentMethod: String, fromVault: Boolean, paymentMethodID: String?,
    ): Order = guarded {
        val (client, userID) = authenticatedClient()
        debug("Sending order ${id.lowercase()}")
        val order = if (paymentMethodID != null) {
            client.postgrest.rpc(
                "place_product_order_with_payment",
                OrderPreferenceRequest(id, items, address, fromVault, paymentMethodID),
            ).decodeList<Order>().firstOrNull()
        } else {
            client.postgrest.rpc(
                "place_product_order",
                OrderRequest(id, items, address, paymentMethod, fromVault),
            ).decodeList<Order>().firstOrNull()
        } ?: throw CommerceException.unavailable()
        if (!sameUuid(order.id, id)) throw CommerceException.unavailable()
        // Read the actual table before confirming, so a successful checkout
        // always has a persisted row the customer/admin can look up by ID.
        val persisted = client.from("orders").select {
            filter {
                eq("id", id)
                eq("user_id", userID)
            }
        }.decodeList<Order>().singleOrNull() ?: throw CommerceException.unavailable()
        checkOwner(userID, client)
        debug("Verified saved order ${persisted.id}")
        persisted
    }

    override suspend fun bookTicket(id: String, event: Event, tier: Pass, quantity: Int): Ticket = guarded {
        if (quantity !in 1..MAX_TICKET_QUANTITY) throw CommerceException.invalidItems()
        val (client, userID) = authenticatedClient()
        debug("Sending ticket ${id.lowercase()} x$quantity")
        val snapshot = event.copy(heldPass = null)
        // Each booking is its own ticket (any number per party); the same id again is a retry.
        val body = client.postgrest.rpc("book_ticket", BookTicketRequest(id, snapshot, tier, quantity)).data
        val reply = WalletJson.decodeFromString(BookTicketReply.serializer(), body)
        if (!reply.ok) throw CommerceException(bookTicketMessage(reply.code))
        val savedID = reply.id ?: throw CommerceException.unavailable()
        val ticket = client.from("tickets").select {
            filter {
                eq("id", savedID)
                eq("user_id", userID)
            }
        }.decodeList<Ticket>().singleOrNull() ?: throw CommerceException.unavailable()
        checkOwner(userID, client)
        if (ticket.event.id != event.id) throw CommerceException.unavailable()
        debug("Verified saved ticket ${ticket.id}")
        ticket
    }

    override suspend fun partnerOpen(): Boolean = runCatching {
        val (client, _) = authenticatedClient()
        client.postgrest.rpc("partner_open").data.trim() == "true"
    }.getOrDefault(false)

    override suspend fun spendTokensForOrder(orderId: String): WalletResult<SpendResult> =
        spend("spend_tokens_for_order", SpendOrderRequest(orderId))

    override suspend fun spendTokensForTicket(ticketId: String): WalletResult<SpendResult> =
        spend("spend_tokens_for_ticket", SpendTicketRequest(ticketId))

    override suspend fun walletRole(): WalletResult<String> = rpcResult {
        val (client, _) = authenticatedClient()
        val body = client.postgrest.rpc("wallet_role").data
        WalletJson.parseToJsonElement(body).jsonPrimitive.content
    }

    private suspend inline fun <reified P : Any> spend(function: String, params: P): WalletResult<SpendResult> = rpcResult {
        val (client, _) = authenticatedClient()
        val body = client.postgrest.rpc(function, params).data
        WalletJson.decodeFromString(SpendResult.serializer(), body)
    }

    /** Runs a wallet RPC: transport and auth problems become [WalletResult.Failure]. */
    private suspend inline fun <T> rpcResult(call: () -> T): WalletResult<T> = walletRpcResult(TAG, call)

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw mapped(e)
    }

    private fun mapped(error: Exception): Exception {
        if (error is CommerceException) return error
        if (error is HttpRequestException || error is IOException) {
            return CommerceException(CommerceException.CONNECT_FAILED)
        }
        if (error is RestException) {
            // A sold-out or unavailable party (RVR03 / RVR04): the same copy in every build.
            val body = "${error.error} ${error.description.orEmpty()} ${error.message.orEmpty()}"
            val code = Regex("\\bRVR0[34]\\b").find(body)?.value
            PartyBookingMessages.forError(code, error.error, body)?.let { return CommerceException(it) }
        }
        if (BuildConfig.DEBUG) {
            Log.w(TAG, error.message ?: error.toString())
            if (error is RestException) {
                return CommerceException("Purchase service error ${error.statusCode}: ${error.error} ${error.description ?: ""}".trim())
            }
            if (error is SerializationException) {
                return CommerceException("The server response couldn't be read. See the CommerceService log in Logcat.")
            }
        }
        return CommerceException.unavailable()
    }

    private fun debug(message: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message)
    }

    private companion object {
        const val TAG = "CommerceService"
    }
}

/**
 * The signed-in user's client, as the PostgREST RPCs run (only a verified-email user; [expectedUserID], when
 * given, must still be the signed-in account). Throws [CommerceException.notAuthenticated] otherwise.
 */
internal suspend fun verifiedClient(expectedUserID: String?): Pair<SupabaseClient, String> {
    val client = SupabaseProvider.client()
    val user = client.auth.currentSessionOrNull()?.user ?: client.auth.retrieveUserForCurrentSession()
    if (!SupabaseProvider.isVerifiedEmailUser(user)) throw CommerceException.notAuthenticated()
    if (expectedUserID != null && !sameUuid(user.id, expectedUserID)) throw CommerceException.notAuthenticated()
    return client to user.id
}

/**
 * Runs a wallet RPC: a missing / switched session becomes [FailureKind.Auth], transport problems
 * [FailureKind.Network] and anything else (HTTP errors, unreadable replies) [FailureKind.Server].
 */
internal suspend inline fun <T> walletRpcResult(tag: String, call: () -> T): WalletResult<T> = try {
    WalletResult.Approved(call())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: CommerceException) {
    WalletResult.Failure(FailureKind.Auth, "not signed in")
} catch (e: HttpRequestException) {
    WalletResult.Failure(FailureKind.Network, e.javaClass.simpleName)
} catch (e: IOException) {
    WalletResult.Failure(FailureKind.Network, e.javaClass.simpleName)
} catch (e: Exception) {
    if (BuildConfig.DEBUG) Log.w(tag, e.message ?: e.toString())
    WalletResult.Failure(FailureKind.Server, e.javaClass.simpleName)
}

@Serializable
private data class CartRow(
    @SerialName("user_id") val userID: String,
    val id: String,
    val product: com.ravers.app.core.model.Product,
    val size: String? = null,
    val quantity: Int,
) {
    val item: VaultItem get() = VaultItem(id, product, size, quantity)
}

@Serializable
private data class OrderRequest(
    @SerialName("p_id") val id: String,
    @SerialName("p_items") val items: List<VaultItem>,
    @SerialName("p_address") val address: ShippingAddress,
    @SerialName("p_payment_method") val paymentMethod: String,
    @SerialName("p_from_vault") val fromVault: Boolean,
)

@Serializable
private data class OrderPreferenceRequest(
    @SerialName("p_id") val id: String,
    @SerialName("p_items") val items: List<VaultItem>,
    @SerialName("p_address") val address: ShippingAddress,
    @SerialName("p_from_vault") val fromVault: Boolean,
    @SerialName("p_method") val methodID: String,
)

/** The most passes one booking holds in the apps (the server allows up to 20). */
const val MAX_TICKET_QUANTITY = 10

@Serializable
private data class BookTicketRequest(
    @SerialName("p_id") val id: String,
    @SerialName("p_event") val event: Event,
    @SerialName("p_tier") val tier: Pass,
    @SerialName("p_quantity") val quantity: Int,
)

@Serializable
private data class BookTicketReply(val ok: Boolean, val id: String? = null, val code: String? = null)

/** `book_ticket` refusals in plain words. */
fun bookTicketMessage(code: String?): String = when (code) {
    "ALREADY_BOOKED" -> "You already have passes for this party. Find them in your Vault."
    "PAYMENT_OPEN" -> "Your last payment for this party is still open. Try again in a few minutes."
    "SOLD_OUT" -> "Not enough passes left. Pick fewer or another pass."
    "PARTY_UNAVAILABLE" -> "This party isn't taking bookings right now."
    else -> "We couldn't save your booking. Please try again."
}

@Serializable
private data class SpendOrderRequest(@SerialName("p_order") val order: String)

@Serializable
private data class SpendTicketRequest(@SerialName("p_ticket") val ticket: String)

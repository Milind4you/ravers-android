package com.ravers.app.features.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.ShippingAddress
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.services.CommerceException
import com.ravers.app.services.CommerceService
import com.ravers.app.services.CommerceServicing
import com.ravers.app.services.PurchaseHistory
import com.ravers.app.services.PurchaseHistoryCaching
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class VaultStore(
    private val userID: String? = null,
    private val service: CommerceServicing = CommerceService(userID),
    private val cache: PurchaseHistoryCaching? = null,
) {
    var items by mutableStateOf<List<VaultItem>>(emptyList())
        private set
    var orders by mutableStateOf<List<Order>>(emptyList())
        private set
    /** Paid passes only: a booking joins this list once its payment is done, never before. */
    var tickets by mutableStateOf<List<Ticket>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isSaving by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var ordersAreCurrent by mutableStateOf(false)
        private set
    var ticketsAreCurrent by mutableStateOf(false)
        private set
    /** True once the last load fetched the Vault items successfully. */
    var itemsAreCurrent by mutableStateOf(false)
        private set
    /** True after the first load attempt finished (successfully or not). */
    var hasLoaded by mutableStateOf(false)
        private set
    private var verifiedOrderIDs by mutableStateOf<Set<String>>(emptySet())

    init {
        val id = userID
        if (id != null) {
            runCatching { cache?.load(id) }.getOrNull()?.let {
                orders = it.orders
                tickets = it.tickets.filter(Ticket::wasPaid)
            }
        }
    }

    /**
     * Serialises loads and writes. A write that arrives while a background reload
     * runs waits for it instead of failing, and can't be overwritten by a stale fetch.
     */
    private val gate = Mutex()

    /** True while a write (Vault item, order or booking) is in flight. Loads never block writes. */
    val isBusy: Boolean get() = isSaving
    val count: Int get() = items.sumOf { it.quantity }
    val goodsTotal: Int get() = items.sumOf { it.total }

    /** The server opened Partner to everyone signed in (`partner_open()`), no purchase needed. */
    var partnerOpen by mutableStateOf(false)
        private set

    val hasPartnerAccess: Boolean
        get() = partnerOpen || orders.any { it.id in verifiedOrderIDs && it.grantsPartnerAccess } ||
            (ticketsAreCurrent && tickets.any { it.isActive })

    /**
     * The server can't be reached, and the last list it gave this phone holds a paid pass (checked in or not).
     * Keeps Offline Groups open with no internet; it never opens the rest of Partner.
     */
    val hasSavedPass: Boolean get() = !ticketsAreCurrent && tickets.any { it.grantsEventChat }

    val isShowingSavedOrders: Boolean get() = !ordersAreCurrent && orders.isNotEmpty()
    val isShowingSavedTickets: Boolean get() = !ticketsAreCurrent && tickets.isNotEmpty()

    /** The pass to show for a party: an active one first, else the latest other booking (not cancelled). */
    fun ticket(eventID: String): Ticket? = tickets(eventID).let { all -> all.firstOrNull { it.isActive } ?: all.firstOrNull() }

    /** Every booking for a party that isn't cancelled, newest first. */
    fun tickets(eventID: String): List<Ticket> = tickets.filter { it.event.id == eventID && it.status != "Cancelled" }

    suspend fun load() {
        if (isLoading) return
        isLoading = true
        try {
            gate.withLock { fetchAll() }
        } finally {
            isLoading = false
        }
    }

    private suspend fun fetchAll() {
        try {
            // All four requests run at the same time (no waterfall).
            val (cart, savedOrders, savedTickets) = coroutineScope {
                val open = async { runCatching { service.partnerOpen() } }
                val c = async { runCatching { service.fetchCart() } }
                val o = async { runCatching { service.fetchOrders() } }
                val t = async { runCatching { service.fetchTickets() } }
                open.await().onSuccess { partnerOpen = it }
                Triple(c.await(), o.await(), t.await())
            }
            val failures = mutableListOf<String>()
            cart.onSuccess {
                // Don't overwrite cart edits that are still saving.
                if (cartPending.isEmpty()) items = it
                itemsAreCurrent = true
            }.onFailure {
                itemsAreCurrent = false
                failures += "Vault items: " + it.message
            }
            savedOrders.onSuccess {
                orders = it
                verifiedOrderIDs = it.map { o -> o.id }.toSet()
                ordersAreCurrent = true
            }.onFailure {
                verifiedOrderIDs = emptySet()
                ordersAreCurrent = false
                failures += "Orders: " + it.message
            }
            savedTickets.onSuccess {
                tickets = it.filter(Ticket::wasPaid)
                ticketsAreCurrent = true
            }.onFailure {
                ticketsAreCurrent = false
                failures += "Passes: " + it.message
            }
            loadError = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
            if (ordersAreCurrent || ticketsAreCurrent) saveHistory()
        } finally {
            hasLoaded = true
        }
    }

    /**
     * Runs one write. A second write while one is in flight is rejected (double-tap guard);
     * a write that overlaps a load queues behind it.
     */
    private suspend fun <T> write(block: suspend () -> T): T {
        if (isSaving) throw CommerceException.busy()
        isSaving = true
        try {
            return gate.withLock { block() }
        } finally {
            isSaving = false
        }
    }

    private fun saveHistory() {
        val id = userID ?: return
        runCatching { cache?.save(PurchaseHistory(id, orders, tickets)) }
    }

    /**
     * Optimistic cart edits: the screen changes at once, then the server saves it. Edits queue behind each
     * other (rapid taps on + are all kept, in order). If the server refuses, that item goes back to how it
     * was and the error is thrown so the screen can say so.
     */
    suspend fun add(product: Product, size: String?) {
        val key = VaultItem.key(product.id, size)
        val quantity = (items.firstOrNull { it.id == key }?.quantity ?: 0) + 1
        saveItem(VaultItem(key, product, size, quantity))
    }

    suspend fun increment(item: VaultItem) {
        val current = items.firstOrNull { it.id == item.id } ?: return
        saveItem(current.copy(quantity = current.quantity + 1))
    }

    suspend fun decrement(item: VaultItem) {
        val current = items.firstOrNull { it.id == item.id } ?: return
        if (current.quantity <= 1) return
        saveItem(current.copy(quantity = current.quantity - 1))
    }

    private suspend fun saveItem(item: VaultItem) {
        if (item.quantity !in 1..99 || item.product.price < 0) throw CommerceException.invalidItems()
        val before = items.firstOrNull { it.id == item.id }
        items = if (before != null) items.map { if (it.id == item.id) item else it } else items + item
        cartWrite(item.id, before) { service.saveCartItem(item) }
    }

    suspend fun remove(item: VaultItem) {
        val before = items.firstOrNull { it.id == item.id } ?: return
        items = items.filterNot { it.id == item.id }
        cartWrite(item.id, before) { service.deleteCartItem(item.id) }
    }

    /** Pending cart edits per item, so a rollback only undoes the newest one still waiting. */
    private val cartPending = mutableMapOf<String, Int>()

    private suspend fun cartWrite(id: String, before: VaultItem?, call: suspend () -> Unit) {
        val ticket = (cartPending[id] ?: 0) + 1
        cartPending[id] = ticket
        try {
            gate.withLock { call() }
        } catch (e: Throwable) {
            // Put the item back the way it was, unless a newer edit of it is already queued.
            if (cartPending[id] == ticket) {
                items = when {
                    before == null -> items.filterNot { it.id == id }
                    items.any { it.id == id } -> items.map { if (it.id == id) before else it }
                    else -> items + before
                }
            }
            throw e
        } finally {
            if (cartPending[id] == ticket) cartPending.remove(id)
        }
    }

    /**
     * The server saves the order and removes its Vault items in one transaction.
     * A stable request ID makes retrying a lost response safe.
     */
    suspend fun placeOrder(
        id: String, checkoutItems: List<VaultItem>, address: ShippingAddress,
        paymentMethod: String, fromVault: Boolean, paymentMethodID: String? = null,
    ): Order {
        if (checkoutItems.isEmpty()) throw CommerceException.invalidItems()
        return write {
            val order = service.placeOrder(id, checkoutItems, address, paymentMethod, fromVault, paymentMethodID)
            orders = listOf(order) + orders.filterNot { it.id == order.id }
            // A successful checkout verifies this row, even if history has not loaded yet.
            verifiedOrderIDs = verifiedOrderIDs + order.id
            saveHistory()
            if (fromVault) {
                val purchased = order.items.map { it.id }.toSet()
                items = items.filterNot { it.id in purchased }
            }
            order
        }
    }

    // Saves the booking to pay for. It stays out of [tickets] until [ticketPaid].
    // Verify with Supabase even when a previous booking is cached locally. A retry sends the same id, so the
    // server returns that booking instead of creating another.
    suspend fun bookTicket(id: String, event: Event, tier: Pass, quantity: Int = 1): Ticket = write {
        service.bookTicket(id, event, tier, quantity).also { if (it.wasPaid) keep(it) }
    }

    /** The server confirmed the payment for [ticket]: it becomes a pass. Ignored while it is unpaid. */
    fun ticketPaid(ticket: Ticket) {
        if (ticket.wasPaid) keep(ticket)
    }

    private fun keep(ticket: Ticket) {
        tickets = listOf(ticket) + tickets.filterNot { it.id == ticket.id }
        saveHistory()
    }
}

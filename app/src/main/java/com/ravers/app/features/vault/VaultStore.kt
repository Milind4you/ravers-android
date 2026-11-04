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

class VaultStore(
    private val userID: String? = null,
    private val service: CommerceServicing = CommerceService(userID),
    private val cache: PurchaseHistoryCaching? = null,
) {
    var items by mutableStateOf<List<VaultItem>>(emptyList())
        private set
    var orders by mutableStateOf<List<Order>>(emptyList())
        private set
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
    private var verifiedOrderIDs by mutableStateOf<Set<String>>(emptySet())

    init {
        val id = userID
        if (id != null) {
            runCatching { cache?.load(id) }.getOrNull()?.let {
                orders = it.orders
                tickets = it.tickets
            }
        }
    }

    val isBusy: Boolean get() = isLoading || isSaving
    val count: Int get() = items.sumOf { it.quantity }
    val goodsTotal: Int get() = items.sumOf { it.total }

    val hasPartnerAccess: Boolean
        get() = orders.any { it.id in verifiedOrderIDs && it.grantsPartnerAccess } ||
            (ticketsAreCurrent && tickets.any { it.isActive })

    val isShowingSavedOrders: Boolean get() = !ordersAreCurrent && orders.isNotEmpty()
    val isShowingSavedTickets: Boolean get() = !ticketsAreCurrent && tickets.isNotEmpty()

    fun ticket(eventID: String): Ticket? = tickets.firstOrNull { it.event.id == eventID && it.status != "Cancelled" }

    suspend fun load() {
        if (isBusy) return
        isLoading = true
        try {
            val (cart, savedOrders, savedTickets) = coroutineScope {
                val c = async { runCatching { service.fetchCart() } }
                val o = async { runCatching { service.fetchOrders() } }
                val t = async { runCatching { service.fetchTickets() } }
                Triple(c.await(), o.await(), t.await())
            }
            val failures = mutableListOf<String>()
            cart.onSuccess { items = it }.onFailure { failures += "Vault items: " + it.message }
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
                tickets = it
                ticketsAreCurrent = true
            }.onFailure {
                ticketsAreCurrent = false
                failures += "Passes: " + it.message
            }
            loadError = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
            if (ordersAreCurrent || ticketsAreCurrent) saveHistory()
        } finally {
            isLoading = false
        }
    }

    private fun saveHistory() {
        val id = userID ?: return
        runCatching { cache?.save(PurchaseHistory(id, orders, tickets)) }
    }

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
        if (isBusy) throw CommerceException.busy()
        if (item.quantity !in 1..99 || item.product.price < 0) throw CommerceException.invalidItems()
        isSaving = true
        try {
            service.saveCartItem(item)
            items = if (items.any { it.id == item.id }) items.map { if (it.id == item.id) item else it } else items + item
        } finally {
            isSaving = false
        }
    }

    suspend fun remove(item: VaultItem) {
        if (isBusy) throw CommerceException.busy()
        isSaving = true
        try {
            service.deleteCartItem(item.id)
            items = items.filterNot { it.id == item.id }
        } finally {
            isSaving = false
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
        if (isBusy) throw CommerceException.busy()
        if (checkoutItems.isEmpty()) throw CommerceException.invalidItems()
        isSaving = true
        try {
            val order = service.placeOrder(id, checkoutItems, address, paymentMethod, fromVault, paymentMethodID)
            orders = listOf(order) + orders.filterNot { it.id == order.id }
            // A successful checkout verifies this row, even if history has not loaded yet.
            verifiedOrderIDs = verifiedOrderIDs + order.id
            saveHistory()
            if (fromVault) {
                val purchased = order.items.map { it.id }.toSet()
                items = items.filterNot { it.id in purchased }
            }
            return order
        } finally {
            isSaving = false
        }
    }

    suspend fun bookTicket(id: String, event: Event, tier: Pass, paymentMethodID: String? = null): Ticket {
        if (isBusy) throw CommerceException.busy()
        // Verify with Supabase even when a previous booking is cached locally.
        // The server's unique user/event key makes retries safe.
        isSaving = true
        try {
            val ticket = service.bookTicket(id, event, tier, paymentMethodID)
            tickets = listOf(ticket) + tickets.filterNot { it.id == ticket.id }
            saveHistory()
            return ticket
        } finally {
            isSaving = false
        }
    }
}

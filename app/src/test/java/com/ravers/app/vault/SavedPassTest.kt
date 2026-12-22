package com.ravers.app.vault

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.ShippingAddress
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.features.party.curatedEvents
import com.ravers.app.features.vault.VaultStore
import com.ravers.app.services.CommerceServicing
import com.ravers.app.services.PurchaseHistory
import com.ravers.app.services.PurchaseHistoryCaching
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** With no internet, a pass saved on the phone keeps Offline Groups open and nothing else. */
class SavedPassTest {
    private val party = curatedEvents().first()

    private fun ticket(payment: String, status: String) = Ticket(
        id = "$payment-$status", event = party, tier = party.passes.first(), quantity = 1, total = 500,
        paymentStatus = payment, status = status, bookedAt = Instant.parse("2026-12-01T10:00:00Z"), code = "CODE",
    )

    private class Server(var online: Boolean, var held: List<Ticket> = emptyList()) : CommerceServicing {
        private fun <T> answer(value: T): T = if (online) value else error("no internet")
        override suspend fun fetchCart() = answer(emptyList<VaultItem>())
        override suspend fun fetchOrders() = answer(emptyList<Order>())
        override suspend fun fetchTickets() = answer(held)
        override suspend fun saveCartItem(item: VaultItem) = Unit
        override suspend fun deleteCartItem(id: String) = Unit
        override suspend fun placeOrder(
            id: String, items: List<VaultItem>, address: ShippingAddress,
            paymentMethod: String, fromVault: Boolean, paymentMethodID: String?,
        ): Order = error("unused")
        override suspend fun bookTicket(id: String, event: Event, tier: Pass, quantity: Int): Ticket = error("unused")
    }

    private class Cache(var history: PurchaseHistory?) : PurchaseHistoryCaching {
        override fun load(userID: String) = history
        override fun save(history: PurchaseHistory) { this.history = history }
    }

    private fun store(server: Server, vararg saved: Ticket) = VaultStore("u1", server, Cache(PurchaseHistory("u1", emptyList(), saved.toList())))

    @Test fun aSavedPassCountsWithNoInternetButDoesNotOpenPartner() = runBlocking {
        for (status in listOf("Confirmed", "Used")) {
            val store = store(Server(online = false), ticket("paid", status))
            store.load()
            assertTrue(status, store.hasSavedPass)
            assertFalse(status, store.hasPartnerAccess)
        }
    }

    @Test fun refundedCancelledOrNoPassStaysLocked() = runBlocking {
        for (saved in listOf(arrayOf(ticket("refunded", "Cancelled")), arrayOf(ticket("paid", "Cancelled")), arrayOf(ticket("pending", "Pending")), emptyArray())) {
            val store = store(Server(online = false), *saved)
            store.load()
            assertFalse(store.hasSavedPass)
        }
    }

    @Test fun onceTheServerAnswersItDecides() = runBlocking {
        val server = Server(online = true, held = emptyList())
        val store = store(server, ticket("paid", "Confirmed"))
        store.load()
        assertFalse("the server says there is no pass", store.hasSavedPass)
        assertFalse(store.hasPartnerAccess)
        server.held = listOf(ticket("paid", "Confirmed"))
        store.load()
        assertTrue(store.hasPartnerAccess)
        server.online = false
        store.load()
        assertFalse(store.hasPartnerAccess)
        assertTrue("signal lost after a good load", store.hasSavedPass)
    }
}

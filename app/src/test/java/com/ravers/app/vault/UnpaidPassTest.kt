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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A booking that isn't paid leaves no trace in the app and never has a QR. */
class UnpaidPassTest {
    private val party = curatedEvents().first()

    private fun ticket(id: String, payment: String, status: String) = Ticket(
        id = id, event = party, tier = party.passes.first(), quantity = 1, total = 500,
        paymentStatus = payment, status = status, bookedAt = Instant.parse("2026-12-01T10:00:00Z"), code = "CODE-$id",
    )
    private val unpaid = ticket("unpaid", "pending", "Pending")
    private val failed = ticket("failed", "failed", "Pending")
    private val paid = ticket("paid", "paid", "Confirmed")

    private class Server(val held: List<Ticket>, val books: Ticket) : CommerceServicing {
        override suspend fun fetchCart() = emptyList<VaultItem>()
        override suspend fun fetchOrders() = emptyList<Order>()
        override suspend fun fetchTickets() = held
        override suspend fun saveCartItem(item: VaultItem) = Unit
        override suspend fun deleteCartItem(id: String) = Unit
        override suspend fun placeOrder(
            id: String, items: List<VaultItem>, address: ShippingAddress,
            paymentMethod: String, fromVault: Boolean, paymentMethodID: String?,
        ): Order = error("unused")
        override suspend fun bookTicket(id: String, event: Event, tier: Pass, quantity: Int) = books
    }

    private class Cache(var history: PurchaseHistory?) : PurchaseHistoryCaching {
        override fun load(userID: String) = history
        override fun save(history: PurchaseHistory) { this.history = history }
    }

    @Test fun onlyAPaidPassHasAQr() {
        assertNull(unpaid.qr)
        assertNull(failed.qr)
        assertEquals("CODE-paid", paid.qr)
    }

    @Test fun unpaidBookingsFromTheServerOrAnOldCacheNeverShow() = runBlocking {
        val cache = Cache(PurchaseHistory("u1", emptyList(), listOf(unpaid, paid)))
        val store = VaultStore("u1", Server(listOf(unpaid, failed, paid), unpaid), cache)
        assertEquals(listOf("paid"), store.tickets.map { it.id })
        store.load()
        assertEquals(listOf("paid"), store.tickets.map { it.id })
        assertEquals("the saved copy is cleaned too", listOf("paid"), cache.history!!.tickets.map { it.id })
    }

    @Test fun aBookingBecomesAPassOnlyOncePaid() = runBlocking {
        val store = VaultStore("u1", Server(emptyList(), unpaid))
        val booked = store.bookTicket("unpaid", party, party.passes.first())
        assertTrue(store.tickets.isEmpty())
        assertNull(store.ticket(party.id))
        store.ticketPaid(booked)
        assertTrue("still unpaid, still hidden", store.tickets.isEmpty())
        store.ticketPaid(booked.copy(paymentStatus = "paid", status = "Confirmed"))
        assertEquals("CODE-unpaid", store.ticket(party.id)?.qr)
    }
}

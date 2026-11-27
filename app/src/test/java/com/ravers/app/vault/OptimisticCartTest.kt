package com.ravers.app.vault

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.ShippingAddress
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.features.vault.VaultStore
import com.ravers.app.services.CommerceServicing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cart edits show at once (optimistic) and go back if the server refuses. */
class OptimisticCartTest {
    private class Slow : CommerceServicing {
        var gate = CompletableDeferred<Unit>()
        var fail = false
        val saved = mutableListOf<Int>()
        override suspend fun fetchCart() = emptyList<VaultItem>()
        override suspend fun fetchOrders() = emptyList<Order>()
        override suspend fun fetchTickets() = emptyList<Ticket>()
        override suspend fun saveCartItem(item: VaultItem) {
            gate.await()
            if (fail) error("Server said no")
            saved += item.quantity
        }
        override suspend fun deleteCartItem(id: String) {
            gate.await()
            if (fail) error("Server said no")
        }
        override suspend fun placeOrder(
            id: String, items: List<VaultItem>, address: ShippingAddress,
            paymentMethod: String, fromVault: Boolean, paymentMethodID: String?,
        ): Order = error("unused")
        override suspend fun bookTicket(id: String, event: Event, tier: Pass, quantity: Int): Ticket = error("unused")
    }

    private val cap = Product("cap", "Cap", "Accessories", 500, isPartnerKey = false, imageName = "cap")

    @Test fun addShowsBeforeTheServerAnswers() = runBlocking {
        val service = Slow()
        val store = VaultStore("u1", service)
        val job = async { store.add(cap, null) }
        yield()
        assertEquals("in the cart while the server is still saving", 1, store.count)
        service.gate.complete(Unit)
        job.await()
        assertEquals(listOf(1), service.saved)
    }

    @Test fun rapidTapsAreAllKeptInOrder() = runBlocking {
        val service = Slow()
        val store = VaultStore("u1", service)
        val a = async { store.add(cap, null) }
        yield()
        val b = async { store.add(cap, null) }
        yield()
        assertEquals(2, store.count)
        service.gate.complete(Unit)
        a.await(); b.await()
        assertEquals(listOf(1, 2), service.saved)
    }

    @Test fun aRefusedAddIsUndone() = runBlocking {
        val service = Slow().apply { fail = true }
        val store = VaultStore("u1", service)
        val job = async { runCatching { store.add(cap, null) } }
        yield()
        assertEquals(1, store.count)
        service.gate.complete(Unit)
        assertTrue(job.await().isFailure)
        assertEquals("rolled back", 0, store.count)
    }

    @Test fun aRefusedRemoveIsUndone() = runBlocking {
        val service = Slow()
        val store = VaultStore("u1", service)
        service.gate.complete(Unit)
        store.add(cap, null)
        service.gate = CompletableDeferred()
        service.fail = true
        val item = store.items.single()
        val job = async { runCatching { store.remove(item) } }
        yield()
        assertEquals("gone at once", 0, store.count)
        service.gate.complete(Unit)
        assertTrue(job.await().isFailure)
        assertEquals("back after the refusal", 1, store.count)
    }
}

package com.ravers.app.walletcore

import com.ravers.app.core.wallet.HistoryItem
import com.ravers.app.core.wallet.PendingPayment
import com.ravers.app.core.wallet.PendingReconciler
import com.ravers.app.core.wallet.WalletLocalState
import com.ravers.app.core.wallet.WalletSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletLocalStateTest {
    @Test fun counterIsSeededOnceThenStrictlyIncreasing() {
        val kv = FakeKv()
        val state = WalletLocalState(kv)
        val first = state.nextCounter(seedMs = 1_000)
        assertEquals(1_001, first)
        var last = first
        repeat(50) {
            val next = state.nextCounter(seedMs = 5) // the seed only applies once
            assertEquals(last + 1, next)
            last = next
        }
        // A fresh instance over the same storage continues, never repeats.
        assertEquals(last + 1, WalletLocalState(kv).nextCounter())
    }

    @Test fun counterIsCommittedSynchronously() {
        val kv = FakeKv()
        WalletLocalState(kv).nextCounter(seedMs = 0)
        assertTrue(kv.syncCommits.any { "ctr" in it })
    }

    @Test fun failedCommitThrowsAndDoesNotAdvance() {
        val kv = FakeKv()
        val state = WalletLocalState(kv)
        val a = state.nextCounter(seedMs = 0)
        kv.failSyncCommits = true
        assertThrows(IllegalStateException::class.java) { state.nextCounter() }
        kv.failSyncCommits = false
        assertEquals(a + 1, state.nextCounter())
    }

    @Test fun registrationAndCacheRoundTrip() {
        val state = WalletLocalState(FakeKv())
        state.setRegistration("8a0e4c1e-0d43-4c1b-9a3e-0f6c3c1f2b10", 42, "BASE64")
        assertEquals(42L, state.kid)
        state.clearRegistration()
        assertNull(state.kid)
        assertEquals("8a0e4c1e-0d43-4c1b-9a3e-0f6c3c1f2b10", state.walletId)
        state.cachedWallet = WalletSnapshot(walletId = "w", status = "active")
        assertEquals("w", state.cachedWallet?.walletId)
    }

    @Test fun pendingAddIsKeyedOnKidCtr() {
        val state = WalletLocalState(FakeKv())
        state.addPending(PendingPayment(kid = 1, ctr = 10, eid = 3, amount = 100, ts = 1000))
        state.addPending(PendingPayment(kid = 1, ctr = 10, eid = 3, amount = 100, ts = 1000))
        state.addPending(PendingPayment(kid = 1, ctr = 11, eid = 3, amount = 250, ts = 1010))
        assertEquals(2, state.pending.size)
        assertEquals(350, state.pendingTotal(3))
        assertEquals(0, state.pendingTotal(4))
    }
}

class PendingReconcilerTest {
    private val ts = 1_793_000_000L
    private fun iso(epoch: Long) = kotlinx.datetime.Instant.fromEpochSeconds(epoch).toString().replace("Z", "+00:00")
    private fun payment(id: String, eid: Long, amount: Long, at: Long) = HistoryItem("payment", id, eid, amount, iso(at), "Bar One")

    @Test fun parsesPostgresTimestamps() {
        assertEquals(1_793_000_000L, PendingReconciler.parseEpochSeconds("2026-10-26T07:33:20+00:00"))
        assertEquals(1_793_000_000L, PendingReconciler.parseEpochSeconds("2026-10-26T07:33:20.123456+00:00"))
        assertEquals(1_793_000_000L, PendingReconciler.parseEpochSeconds("2026-10-26T13:03:20+05:30"))
    }

    @Test fun matchesByEventAmountAndRedeemWindow() {
        val pending = listOf(
            PendingPayment(1, 5, eid = 2, amount = 450, ts = ts),
            PendingPayment(1, 6, eid = 2, amount = 450, ts = ts + 10),
            PendingPayment(1, 7, eid = 2, amount = 100, ts = ts + 20),
        )
        val history = listOf(
            payment("p-old", 2, 450, ts - 3_600), // an older payment of the same amount: outside the window
            payment("p1", 2, 450, ts + 30),
            HistoryItem("topup", "t1", 2, 450, iso(ts + 40)),
            payment("p-other-event", 3, 100, ts + 25),
        )
        val (keep, removed) = PendingReconciler.reconcile(pending, history, serverNowSeconds = ts + 60)
        assertEquals(listOf(5L), removed.map { it.ctr }) // p1 matches one entry only
        assertEquals(listOf(6L, 7L), keep.map { it.ctr })
    }

    @Test fun dropsEntriesThatCanNoLongerBeRedeemed() {
        val pending = listOf(PendingPayment(1, 5, eid = 2, amount = 450, ts = ts))
        val stillValid = PendingReconciler.reconcile(pending, emptyList(), ts + PendingReconciler.QR_MAX_AGE_S)
        assertEquals(1, stillValid.first.size)
        val expired = PendingReconciler.reconcile(pending, emptyList(), ts + PendingReconciler.QR_MAX_AGE_S + PendingReconciler.SLACK_S + 1)
        assertEquals(1, expired.second.size)
        // Without server time nothing expires.
        assertEquals(1, PendingReconciler.reconcile(pending, emptyList(), null).first.size)
    }

    @Test fun stateReconcileRemovesSettledEntries() {
        val state = WalletLocalState(FakeKv())
        state.addPending(PendingPayment(9, 1, eid = 2, amount = 300, ts = ts))
        val removed = state.reconcile(listOf(payment("p", 2, 300, ts + 5)), ts + 10)
        assertEquals(1, removed.size)
        assertTrue(state.pending.isEmpty())
    }
}

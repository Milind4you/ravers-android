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
        state.addPending(PendingPayment(kid = 1, ctr = 10, amount = 100, ts = 1000))
        state.addPending(PendingPayment(kid = 1, ctr = 10, amount = 100, ts = 1000))
        state.addPending(PendingPayment(kid = 1, ctr = 11, amount = 250, ts = 1010))
        assertEquals(2, state.pending.size)
        assertEquals(350, state.pendingTotal())
    }

    @Test fun `pendingTotal has no event`() {
        val state = WalletLocalState(FakeKv())
        assertEquals(0, state.pendingTotal())
        state.addPending(PendingPayment(kid = 1, ctr = 1, amount = 100, ts = 1000))
        state.addPending(PendingPayment(kid = 1, ctr = 2, amount = 40, ts = 1001))
        assertEquals(140, state.pendingTotal())
        // Old on-disk entries that still carry an eid decode fine.
        val kv = FakeKv().apply { values["pending"] = """[{"kid":1,"ctr":9,"eid":2,"amount":5,"ts":1}]""" }
        assertEquals(5, WalletLocalState(kv).pendingTotal())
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

    @Test fun matchesByAmountAndRedeemWindow() {
        val pending = listOf(
            PendingPayment(1, 5, amount = 450, ts = ts),
            PendingPayment(1, 6, amount = 450, ts = ts + 10),
            PendingPayment(1, 7, amount = 100, ts = ts + 20),
        )
        val history = listOf(
            payment("p-old", 2, 450, ts - 3_600), // an older payment of the same amount: outside the window
            payment("p1", 2, 450, ts + 30),
            HistoryItem("topup", "t1", 2, 450, iso(ts + 40)),
        )
        val (keep, removed) = PendingReconciler.reconcile(pending, history, serverNowSeconds = ts + 60)
        assertEquals(listOf(5L), removed.map { it.ctr }) // p1 matches one entry only
        assertEquals(listOf(6L, 7L), keep.map { it.ctr })
    }

    @Test fun dropsEntriesThatCanNoLongerBeRedeemed() {
        val pending = listOf(PendingPayment(1, 5, amount = 450, ts = ts))
        val stillValid = PendingReconciler.reconcile(pending, emptyList(), ts + PendingReconciler.QR_MAX_AGE_S)
        assertEquals(1, stillValid.first.size)
        val expired = PendingReconciler.reconcile(pending, emptyList(), ts + PendingReconciler.QR_MAX_AGE_S + PendingReconciler.SLACK_S + 1)
        assertEquals(1, expired.second.size)
        // Without server time nothing expires.
        assertEquals(1, PendingReconciler.reconcile(pending, emptyList(), null).first.size)
    }

    private fun keyed(id: String, eid: Long, amount: Long, at: Long, kid: Long, ctr: Long) =
        HistoryItem("payment", id, eid, amount, iso(at), "Bar One", kid = kid, ctr = ctr)

    /** Review finding: another key's payment of the same amount in the same window must not clear ours. */
    @Test fun aPaymentFromAnotherKeyNeverClearsOurPendingEntry() {
        val ours = PendingPayment(kid = 42, ctr = 7, amount = 100, ts = ts)
        val history = listOf(keyed("p-other-phone", 2, 100, ts + 10, kid = 77, ctr = 5))
        val (keep, removed) = PendingReconciler.reconcile(listOf(ours), history, serverNowSeconds = ts + 20)
        assertEquals(listOf(ours), keep)
        assertTrue(removed.isEmpty())
        // Same key, another counter: also not ours.
        val sameKey = PendingReconciler.reconcile(listOf(ours), listOf(keyed("p2", 2, 100, ts + 10, kid = 42, ctr = 8)), ts + 20)
        assertEquals(listOf(ours), sameKey.first)
    }

    @Test fun exactKidCtrMatchClearsRegardlessOfAmountAndTime() {
        val a = PendingPayment(kid = 42, ctr = 7, amount = 100, ts = ts)
        val b = PendingPayment(kid = 42, ctr = 8, amount = 100, ts = ts + 5)
        val history = listOf(
            keyed("p-b", 2, 100, ts + 900, kid = 42, ctr = 8), // a replay accepted late still matches exactly
            keyed("p-other", 2, 100, ts + 6, kid = 77, ctr = 1),
        )
        val (keep, removed) = PendingReconciler.reconcile(listOf(a, b), history, serverNowSeconds = ts + 30)
        assertEquals(listOf(b), removed)
        assertEquals(listOf(a), keep)
    }

    @Test fun heuristicOnlyUsesRowsWithoutKidCtr() {
        val p = PendingPayment(kid = 42, ctr = 7, amount = 100, ts = ts)
        // A keyed row for someone else is never borrowed by the fallback; a legacy row still matches.
        val withLegacy = PendingReconciler.reconcile(
            listOf(p),
            listOf(keyed("p-other", 2, 100, ts + 10, kid = 77, ctr = 5), payment("p-legacy", 2, 100, ts + 12)),
            ts + 20,
        )
        assertEquals(listOf(p), withLegacy.second)
    }

    @Test fun serverWindowOnlyWidensTheDefaults() {
        val wide = PendingReconciler.Window.from(maxAgeS = 600, maxFutureS = 120)
        assertEquals(600L, wide.maxAgeS)
        assertEquals(120L, wide.maxFutureS)
        assertEquals(PendingReconciler.Window.DEFAULT, PendingReconciler.Window.from(30, 5))
        assertEquals(PendingReconciler.Window.DEFAULT, PendingReconciler.Window.from(null, -1))
        val p = PendingPayment(kid = 1, ctr = 1, amount = 100, ts = ts)
        val at = ts + PendingReconciler.QR_MAX_AGE_S + PendingReconciler.SLACK_S + 1
        assertEquals(1, PendingReconciler.reconcile(listOf(p), emptyList(), at).second.size)
        assertEquals(1, PendingReconciler.reconcile(listOf(p), emptyList(), at, wide).first.size)
    }

    @Test fun historyRowsParseKidAndCtr() {
        val json = """{"ok":true,"wallet_id":"w","status":"active","balance":0,"lots":[],"history":[
            {"type":"payment","id":"p1","eid":2,"amount":450,"at":"2026-11-05T21:00:00+00:00","vendor_name":"Bar","kid":42,"ctr":1793000000001},
            {"type":"topup","id":"t1","eid":2,"amount":500,"at":"2026-11-05T20:00:00+00:00"}],"server_time_ms":1}"""
        val w = com.ravers.app.core.wallet.WalletJson.decodeFromString(WalletSnapshot.serializer(), json)
        assertEquals(42L, w.history[0].kid)
        assertEquals(1_793_000_000_001L, w.history[0].ctr)
        assertNull(w.history[1].kid)
        assertNull(w.history[1].ctr)
    }

    @Test fun stateReconcileRemovesSettledEntries() {
        val state = WalletLocalState(FakeKv())
        state.addPending(PendingPayment(9, 1, amount = 300, ts = ts))
        val removed = state.reconcile(listOf(payment("p", 2, 300, ts + 5)), ts + 10)
        assertEquals(1, removed.size)
        assertTrue(state.pending.isEmpty())
    }
}

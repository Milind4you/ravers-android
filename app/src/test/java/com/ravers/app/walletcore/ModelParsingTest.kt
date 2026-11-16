package com.ravers.app.walletcore

import com.ravers.app.core.wallet.CloseEventResponse
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.FreezeResponse
import com.ravers.app.core.wallet.KeyRegisterRequest
import com.ravers.app.core.wallet.KeyRegisterResponse
import com.ravers.app.core.wallet.OpenEventsResponse
import com.ravers.app.core.wallet.RedeemOutcome
import com.ravers.app.core.wallet.RedeemRequest
import com.ravers.app.core.wallet.RefundResponse
import com.ravers.app.core.wallet.SettlementResponse
import com.ravers.app.core.wallet.TillPaymentsResponse
import com.ravers.app.core.wallet.TillRegisterResponse
import com.ravers.app.core.wallet.TillSyncResponse
import com.ravers.app.core.wallet.TopupCompleteResponse
import com.ravers.app.core.wallet.TopupResponse
import com.ravers.app.core.wallet.WalletFlags
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletSnapshot
import com.ravers.app.services.FunctionsClient
import com.ravers.app.services.TillService
import kotlinx.serialization.DeserializationStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Representative bodies copied from the shapes in CONTRACT sections 2/3/5 and 202611050002_wallet_functions.sql. */
class ModelParsingTest {
    private fun <T> ok(body: String, d: DeserializationStrategy<T>): T {
        val r = FunctionsClient.mapResponse(200, body, d)
        assertTrue("expected Approved, got $r", r is WalletResult.Approved)
        return (r as WalletResult.Approved).value
    }

    @Test fun flags() {
        val f = WalletJson.decodeFromString(
            WalletFlags.serializer(),
            """{"wallet_enabled": true, "staff": [{"eid": 1, "event_ref": "evt-void-frequency", "role": "organizer", "vendor_id": null},
               {"eid": 2, "event_ref": "evt-bassment-004", "role": "staff", "vendor_id": "6f1c2a8e-3b7d-4e55-9a10-2c4d5e6f7a8b"}], "is_admin": false}""",
        )
        assertTrue(f.walletEnabled)
        assertEquals(2, f.staff.size)
        assertNull(f.staff[0].vendorId)
        assertEquals("staff", f.staff[1].role)
        val empty = WalletJson.decodeFromString(WalletFlags.serializer(), """{"wallet_enabled": false, "staff": [], "is_admin": false}""")
        assertFalse(empty.walletEnabled)
    }

    @Test fun registerKey() {
        val r = ok("""{"ok":true,"kid":17,"wallet_id":"0b9d1f5e-8a7c-4f3e-9d2b-1a2b3c4d5e6f","server_time_ms":1793000000123}""", KeyRegisterResponse.serializer())
        assertEquals(17L, r.kid)
        assertEquals(1_793_000_000_123L, r.serverTimeMs)
        val body = WalletJson.encodeToString(KeyRegisterRequest.serializer(), KeyRegisterRequest("BAAA", "android", 1_793_000_000, "c2ln"))
        assertEquals("""{"public_key":"BAAA","platform":"android","ts":1793000000,"pop_sig":"c2ln"}""", body)
    }

    @Test fun `parses universal wallet`() {
        val w = ok(
            """{"ok": true, "wallet_id": "0b9d1f5e-8a7c-4f3e-9d2b-1a2b3c4d5e6f", "status": "active", "balance": 1550,
               "next_expiry": {"amount": 550, "expires_at": "2026-11-20T00:00:00+00:00"},
               "lots": [{"id": "a1", "amount": 1000, "remaining": 550, "expires_at": "2026-11-20T00:00:00+00:00"},
                        {"id": "b2", "amount": 1000, "remaining": 1000, "expires_at": "2027-02-01T00:00:00+00:00"}],
               "history": [{"type": "payment", "id": "5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f", "eid": 2, "amount": 450,
                            "at": "2026-11-05T21:14:03.512894+00:00", "vendor_name": "Main Bar", "kid": 3, "ctr": 9},
                           {"type": "topup", "id": "9c8b7a6f-1a2b-4c3d-8e9f-0a1b2c3d4e5f", "eid": null, "amount": 2000,
                            "at": "2026-11-05T20:00:00+00:00"},
                           {"type": "expired", "id": "3c8b7a6f-1a2b-4c3d-8e9f-0a1b2c3d4e5f", "eid": null, "amount": 200,
                            "at": "2026-10-02T01:00:00+00:00"},
                           {"type": "order", "id": "o1", "eid": null, "amount": 300, "at": "2026-11-06T10:00:00+00:00", "label": "Hoodie"}],
               "server_time_ms": 1793000000123}""",
            WalletSnapshot.serializer(),
        )
        assertEquals(1550L, w.balance)
        assertEquals(2, w.lots.size)
        assertEquals(550L, w.lots[0].remaining)
        assertEquals("2027-02-01T00:00:00+00:00", w.lots[1].expiresAt)
        assertEquals(550L, w.nextExpiry?.amount)
        assertEquals("2026-11-20T00:00:00+00:00", w.nextExpiry?.expiresAt)
        assertEquals(4, w.history.size)
        assertEquals(2L, w.history[0].eid)
        assertEquals("expired", w.history[2].type)
        assertNull(w.history[2].eid)
        assertNull(w.history[1].vendorName)
        assertEquals("Hoodie", w.history[3].label)
        assertFalse(w.isFrozen)
        val none = ok("""{"ok":true,"wallet_id":null,"status":"active","balance":0,"next_expiry":null,"lots":[],"history":[],"server_time_ms":1}""", WalletSnapshot.serializer())
        assertNull(none.walletId)
        assertNull(none.nextExpiry)
        assertEquals(0L, none.balance)
    }

    @Test fun spendResultIgnoresUnknownKeys() {
        val r = ok("""{"ok":true,"balance":700,"paid_at":"2026-11-06T10:00:00+00:00","replay":false}""", SpendResult.serializer())
        assertEquals(700L, r.balance)
        val bad = WalletJson.decodeFromString(SpendResult.serializer(), """{"ok":false,"code":"PRICE_MISMATCH"}""")
        assertEquals("PRICE_MISMATCH", bad.code)
    }

    @Test fun eventsAndTopups() {
        val e = ok(
            """{"ok":true,"events":[{"eid":2,"event_ref":"evt-bassment-004","name":"Bassment 004",
               "starts_at":"2026-11-08T16:00:00+00:00","ends_at":"2026-11-08T23:30:00+00:00"}]}""",
            OpenEventsResponse.serializer(),
        )
        assertEquals("evt-bassment-004", e.events.single().eventRef)
        val t = ok(
            """{"ok":true,"topup_id":"1f2e3d4c-5b6a-4978-8a9b-0c1d2e3f4a5b","gateway":"dummy",
               "checkout":{"type":"dummy","order_id":"dummy_order_1f2e3d4c-5b6a-4978-8a9b-0c1d2e3f4a5b"}}""",
            TopupResponse.serializer(),
        )
        assertEquals("dummy", t.checkout?.type)
        val c = ok("""{"ok":true,"status":"already_credited","balance":2000}""", TopupCompleteResponse.serializer())
        assertEquals(2000L, c.balance)
    }

    @Test fun tillEndpoints() {
        assertEquals(
            "7e6d5c4b-3a29-4817-8f6e-5d4c3b2a1908",
            ok("""{"ok":true,"till_id":"7e6d5c4b-3a29-4817-8f6e-5d4c3b2a1908","server_time_ms":1793000000000}""", TillRegisterResponse.serializer()).tillId,
        )
        val s = ok(
            """{"ok": true, "till": {"id": "7e6d5c4b-3a29-4817-8f6e-5d4c3b2a1908", "eid": 2, "vendor_id": "6f1c2a8e-3b7d-4e55-9a10-2c4d5e6f7a8b",
               "vendor_name": "Main Bar", "organizer_id": "11111111-2222-4333-8444-555555555555"},
               "event": {"eid": 2, "name": "Bassment 004", "ends_at": "2026-11-08T23:30:00+00:00", "status": "open"},
               "menu": [{"id": "a1", "name": "Beer", "price": 300}, {"id": "a2", "name": "Water", "price": 50}],
               "role": "supervisor", "server_time_ms": 1793000000000}""",
            TillSyncResponse.serializer(),
        )
        assertEquals(2, s.menu.size)
        assertEquals("Main Bar", s.till.vendorName)
        val p = ok(
            """{"ok":true,"payments":[{"payment_id":"5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f","order_id":"o_abc","amount":450,
               "accepted_at":"2026-11-05T21:14:03.512894+00:00","status":"posted","wallet_id":"0b9d1f5e-8a7c-4f3e-9d2b-1a2b3c4d5e6f"},
               {"payment_id":"6d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f","order_id":"o_def","amount":50,
               "accepted_at":"2026-11-05T21:10:00+00:00","status":"reversed"}]}""",
            TillPaymentsResponse.serializer(),
        )
        assertNull(p.payments[1].walletId)
        assertEquals(1550L, ok("""{"ok":true,"payment_id":"5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f","status":"reversed","balance":1550}""", RefundResponse.serializer()).balance)
        assertEquals("frozen", ok("""{"ok":true,"status":"frozen"}""", FreezeResponse.serializer()).status)
        val st = ok(
            """{"ok": true, "eid": 2, "fee_bps": 250,
               "organizers": [{"organizer_id": "11111111-2222-4333-8444-555555555555", "name": "Bassment Collective", "gross": 12000,
                               "reversed": 450, "net_collected": 11550, "fee": 288, "payable": 11262, "payments": 31}],
               "totals": {"gross": 12000, "reversed": 450, "net_collected": 11550, "fee": 288, "payable": 11262, "payments": 31},
               "forfeited_total": 700}""",
            SettlementResponse.serializer(),
        )
        assertEquals(11262L, st.totals.payable)
        val close = ok("""{"ok":true,"purses_closed":14,"forfeited_total":3100,"already_closed":true}""", CloseEventResponse.serializer())
        assertTrue(close.alreadyClosed)
    }

    @Test fun errorEnvelopes() {
        val d = WalletSnapshot.serializer()
        val disabled = FunctionsClient.mapResponse(403, """{"ok":false,"code":"WALLET_DISABLED","message":"wallet is not enabled"}""", d)
        assertEquals(WalletResult.Declined("WALLET_DISABLED", "wallet is not enabled", 403), disabled)
        assertEquals(FailureKind.Auth, (FunctionsClient.mapResponse(401, """{"ok":false,"code":"UNAUTHENTICATED"}""", d) as WalletResult.Failure).kind)
        assertEquals(FailureKind.Server, (FunctionsClient.mapResponse(500, """{"ok":false,"code":"INTERNAL"}""", d) as WalletResult.Failure).kind)
        assertEquals(FailureKind.Server, (FunctionsClient.mapResponse(502, "<html>bad gateway</html>", d) as WalletResult.Failure).kind)
        assertEquals("EVENT_CLOSED", (FunctionsClient.mapResponse(409, """{"ok":false,"code":"EVENT_CLOSED","message":"closed"}""", TopupResponse.serializer()) as WalletResult.Declined).code)
        // ok:true but a body that doesn't fit the model is a server failure, never a crash.
        assertEquals(FailureKind.Server, (FunctionsClient.mapResponse(200, """{"ok":true,"kid":"x"}""", KeyRegisterResponse.serializer()) as WalletResult.Failure).kind)
    }

    @Test fun redeemMapping() {
        assertEquals(
            RedeemOutcome.Approved("5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f", 450, 1100, false),
            TillService.mapRedeemResponse(200, """{"ok":true,"status":"APPROVED","payment_id":"5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f","amount":450,"balance":1100,"replay":false}"""),
        )
        assertEquals(
            true,
            (TillService.mapRedeemResponse(200, """{"ok":true,"status":"APPROVED","payment_id":"p","amount":450,"balance":1100,"replay":true}""") as RedeemOutcome.Approved).replay,
        )
        assertEquals(
            RedeemOutcome.Declined("INSUFFICIENT_BALANCE", "Not enough tokens"),
            TillService.mapRedeemResponse(200, """{"ok":true,"status":"DECLINED","code":"INSUFFICIENT_BALANCE","message":"Not enough tokens"}"""),
        )
        assertEquals(RedeemOutcome.Declined("BAD_QR", "bad qr"), TillService.mapRedeemResponse(400, """{"ok":false,"code":"BAD_QR","message":"bad qr"}"""))
        assertEquals(FailureKind.Auth, (TillService.mapRedeemResponse(401, """{"ok":false,"code":"UNAUTHENTICATED"}""") as RedeemOutcome.Failure).kind)
        assertEquals(FailureKind.Server, (TillService.mapRedeemResponse(503, "") as RedeemOutcome.Failure).kind)
        assertEquals(RedeemOutcome.NoConnection, TillService.mapRedeem(FunctionsClient.Raw.Network(java.io.IOException("timeout"))))
        // The request model never prints the QR.
        assertFalse(RedeemRequest("RVR1:SECRET", 450, "o_1").toString().contains("RVR1"))
    }
}

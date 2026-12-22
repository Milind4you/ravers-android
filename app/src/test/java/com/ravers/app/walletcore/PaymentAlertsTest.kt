package com.ravers.app.walletcore

import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.PaymentAlert
import com.ravers.app.core.wallet.PaymentAlertItem
import com.ravers.app.core.wallet.PaymentAlertList
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.organizer.alertAmount
import com.ravers.app.features.organizer.alertBought
import com.ravers.app.features.organizer.alertCopy
import com.ravers.app.features.organizer.alertTime
import com.ravers.app.features.organizer.alertsCardLine
import com.ravers.app.features.organizer.askMessage
import com.ravers.app.features.organizer.asksFirst
import com.ravers.app.features.organizer.closedLine
import com.ravers.app.features.organizer.closedTitle
import com.ravers.app.features.organizer.shortOrderNumber
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.OrganizerServicing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payment alerts for super admins (202612200035): the server's reply, the texts, the card and the store. */
class PaymentAlertsTest {
    private fun alert(
        kind: String,
        state: String = "needs_you",
        refund: String? = null,
        retrying: Boolean = false,
        bought: String = "order",
        items: List<PaymentAlertItem>? = null,
        party: String? = null,
        amount: Long = 499,
        paid: Double? = null,
        currency: String? = null,
        closedAt: String? = null,
        id: Long = 1,
    ) = PaymentAlert(
        id = id, kind = kind, state = state, refund = refund, retrying = retrying, bought = bought, items = items, party = party,
        amount = amount, paidAmount = paid, currency = currency, gatewayOrderId = "3f2a91c4-1111-4222-8333-44445555b07e",
        createdAt = "2026-12-20T09:12:00+00:00", closedAt = closedAt,
    )

    private val refused = alert("gateway_refund_failed", refund = "refused", retrying = true)

    @Test fun decodesTheServerReply() {
        val list = WalletJson.decodeFromString(PaymentAlertList.serializer(), """{"ok": true, "alerts": [
            {"id": 7, "kind": "gateway_refund_failed", "state": "needs_you", "refund": "refused", "retrying": true, "bought": "ticket",
             "items": [{"name": "GA", "quantity": 2}], "party": "T27", "amount": 998, "gateway_order_id": "o1", "payment_id": "p1",
             "created_at": "2026-12-20T03:31:12.81729+00:00"},
            {"id": 5, "kind": "gateway_amount_mismatch", "state": "sorted", "retrying": false, "bought": "order", "amount": 499,
             "items": [{"name": "TEE", "size": "L", "quantity": 1}, {"name": "CAP", "quantity": 3}],
             "paid_amount": 12.50, "currency": "USD", "gateway_order_id": "o2", "payment_id": "p2",
             "created_at": "2026-12-19T03:31:12+00:00", "closed_at": "2026-12-20T03:31:12.5+00:00", "something_new": {"a": 1}}]}""")
        assertTrue(list.ok)
        val (first, second) = list.alerts
        assertEquals(listOf(7L, "gateway_refund_failed", "needs_you", "refused", true, "ticket", "T27", 998L, "o1"),
            listOf(first.id, first.kind, first.state, first.refund, first.retrying, first.bought, first.party, first.amount, first.gatewayOrderId))
        assertEquals(listOf(PaymentAlertItem("GA", null, 2)), first.items)
        assertNull(first.closedAt)
        assertEquals(listOf(PaymentAlertItem("TEE", "L", 1), PaymentAlertItem("CAP", null, 3)), second.items)
        assertEquals(12.5, second.paidAmount!!, 0.0)
        assertEquals("USD", second.currency)
        assertEquals(Instant.parse("2026-12-20T03:31:12.5Z"), Instant.parse(second.closedAt!!))

        val no = WalletJson.decodeFromString(PaymentAlertList.serializer(), """{"ok": false, "code": "NOT_ADMIN"}""")
        assertEquals(listOf(false, "NOT_ADMIN", 0), listOf(no.ok, no.code, no.alerts.size))
    }

    @Test fun onlyFinishedOrAutomaticPaymentsLeaveThePersonAlone() {
        val states = listOf("needs_you", "on_its_way", "returned", "sorted", "something_new")
        assertEquals(listOf(true, false, false, false, true), states.map { alert("gateway_duplicate_payment", state = it).needsYou })
    }

    @Test fun everyProblemSaysWhatHappenedAndWhatToDo() {
        fun check(a: PaymentAlert, title: String, what: String, todo: String) {
            val c = alertCopy(a)
            assertEquals(title, c.title)
            assertEquals(what, c.what)
            assertEquals(todo, c.todo)
        }
        check(refused, "Refund refused",
            "This payment bought nothing. Cashfree refused to send it back, and the server keeps trying.",
            "Send it back in the Cashfree dashboard.")
        check(refused.copy(retrying = false), "Refund refused",
            "This payment bought nothing. Cashfree refused to send it back, and the server has stopped trying.",
            "Send it back in the Cashfree dashboard.")
        check(alert("gateway_refund_failed", refund = "cancelled"), "Refund stopped",
            "This payment bought nothing. Cashfree began to send it back, then stopped.",
            "Send it back in the Cashfree dashboard.")
        check(alert("gateway_payment_unapplied"), "Check this payment",
            "It came in for an order that was already marked as paid or shipped.",
            "If it's an extra payment, send it back in the Cashfree dashboard.")
        check(alert("gateway_payment_unapplied", bought = "ticket"), "Check this payment",
            "It came in for a pass that was already marked as paid.",
            "If it's an extra payment, send it back in the Cashfree dashboard.")
        check(alert("gateway_amount_mismatch", paid = 400.0), "Wrong amount paid",
            "₹400 came in, but the price is ₹499. Nothing was confirmed.",
            "Send it back in the Cashfree dashboard.")
        check(alert("gateway_amount_mismatch", paid = 12.5, currency = "USD"), "Wrong amount paid",
            "12.50 USD came in, but the price is ₹499. Nothing was confirmed.",
            "Send it back in the Cashfree dashboard.")
        check(alert("gateway_duplicate_payment"), "Paid twice",
            "This order was already paid when a second payment came in.",
            "Send the extra payment back in the Cashfree dashboard.")
        check(alert("gateway_duplicate_payment", bought = "ticket"), "Paid twice",
            "This pass was already paid when a second payment came in.",
            "Send the extra payment back in the Cashfree dashboard.")
        check(alert("topup_duplicate_payment", bought = "topup"), "Paid twice",
            "These Rave Tokens were already paid when a second payment came in.",
            "Send the extra payment back in the Cashfree dashboard.")
        check(alert("gateway_topup_refused", bought = "topup"), "Tokens not added",
            "The payment came in, but the Rave Tokens could not be added.",
            "If the buyer got no tokens for it, send it back in the Cashfree dashboard.")
        for (kind in listOf("gateway_payment_reused", "topup_payment_reused")) check(alert(kind), "One payment, two orders",
            "Cashfree reported the same payment for two orders. It only counted for the first one.",
            "Check this order in the Cashfree dashboard.")
        check(alert("gateway_something_new"), "Check this payment", "Something went wrong with it.", "Look it up in the Cashfree dashboard.")
    }

    @Test fun theAmountIsWhatCameIn() {
        assertEquals("₹998", alertAmount(alert("gateway_refund_failed", amount = 998)))
        assertEquals("₹1,23,456", alertAmount(alert("gateway_duplicate_payment", amount = 123_456)))
        assertEquals("₹400", alertAmount(alert("gateway_amount_mismatch", paid = 400.0)))
        assertEquals("₹1,400.50", alertAmount(alert("gateway_amount_mismatch", paid = 1400.5, currency = "INR")))
        assertEquals("12.50 USD", alertAmount(alert("gateway_amount_mismatch", paid = 12.5, currency = "USD")))
    }

    @Test fun whatWasBought() {
        assertEquals("GA ×2, Void Frequency", alertBought(alert("x", bought = "ticket", items = listOf(PaymentAlertItem("GA", null, 2)), party = "VOID FREQUENCY")))
        assertEquals("VIP Deck, T27", alertBought(alert("x", bought = "ticket", items = listOf(PaymentAlertItem("VIP Deck", null, 1)), party = "T27")))
        assertEquals("the pass was deleted", "Party pass", alertBought(alert("x", bought = "ticket")))
        assertEquals("Shop order: Bassline Tech Hoodie L ×2, SIN-1", alertBought(alert("x", items = listOf(
            PaymentAlertItem("Bassline Tech Hoodie", "L", 2), PaymentAlertItem("SIN-1", null, 1)))))
        assertEquals("the order was deleted", "Shop order", alertBought(alert("x")))
        assertEquals("Shop order: Item ×3", alertBought(alert("x", items = listOf(PaymentAlertItem(null, null, 3)))))
        assertEquals("Rave Tokens", alertBought(alert("x", bought = "topup")))
        assertEquals("Payment", alertBought(alert("x", bought = "something_new")))
    }

    @Test fun orderNumbersAreShortenedInTheMiddle() {
        assertEquals("3f2a91c4…b07e", shortOrderNumber("3f2a91c4-1111-4222-8333-44445555b07e"))
        assertEquals("order_123", shortOrderNumber("order_123"))
    }

    @Test fun theLowerSection() {
        val back = alert("gateway_payment_unapplied", state = "returned", closedAt = "2026-12-19T09:00:00+00:00")
        assertEquals("Sent back to the bank" to "Automatic, 19 Dec", closedTitle(back) to closedLine(back))
        val way = alert("gateway_payment_unapplied", state = "on_its_way")
        assertEquals("On its way back" to "Automatic, nothing to do", closedTitle(way) to closedLine(way))
        val done = alert("gateway_amount_mismatch", state = "sorted", closedAt = "2026-12-18T09:00:00+00:00")
        assertEquals("Wrong amount paid" to "Marked as sorted, 18 Dec", closedTitle(done) to closedLine(done))
        assertEquals("no time from the server", "Marked as sorted", closedLine(done.copy(closedAt = null)))
        assertEquals("Automatic", closedLine(back.copy(closedAt = "?")))
    }

    @Test fun theCardSaysHowManyPaymentsNeedAPerson() {
        val quiet = listOf(alert("x", state = "sorted"), alert("x", state = "on_its_way"), alert("x", state = "returned"))
        assertEquals("Checking payments", alertsCardLine(null, null))
        assertEquals("Couldn't load. Tap to try again.", alertsCardLine(null, "No connection"))
        assertEquals("Nothing needs you", alertsCardLine(emptyList(), null))
        assertEquals("Nothing needs you", alertsCardLine(quiet, null))
        assertEquals("1 payment needs you", alertsCardLine(quiet + refused, null))
        assertEquals("the last list is kept when a refresh fails", "2 payments need you", alertsCardLine(quiet + refused + refused, "No connection"))
    }

    @Test fun onlyARefusedRefundAsksFirst() {
        assertTrue(asksFirst(refused))
        assertTrue(asksFirst(refused.copy(state = "sorted", retrying = false)))
        assertFalse(asksFirst(alert("gateway_refund_failed", refund = "cancelled")))
        assertFalse(asksFirst(alert("gateway_payment_unapplied")))
        assertFalse(asksFirst(alert("gateway_duplicate_payment")))
    }

    @Test fun theQuestionSaysWhatHappensToTheAutomaticRefund() {
        assertEquals("Marking it as sorted stops the automatic refund, so the buyer isn't paid twice.", askMessage(refused))
        assertEquals("after 6 months the server has stopped by itself", "The server has stopped trying to send it back.",
            askMessage(refused.copy(retrying = false)))
        assertEquals("Cashfree gets asked again within 5 minutes. If the buyer already has the money, they would be paid twice.",
            askMessage(refused.copy(state = "sorted", retrying = false)))
    }

    @Test fun textsHaveNoDashes() {
        val kinds = listOf("gateway_refund_failed", "gateway_payment_unapplied", "gateway_amount_mismatch", "gateway_duplicate_payment",
            "gateway_payment_reused", "gateway_topup_refused", "topup_duplicate_payment", "topup_payment_reused", "new")
        for (k in kinds) for (b in listOf("order", "ticket", "topup")) for (r in listOf("refused", "cancelled")) {
            val c = alertCopy(alert(k, bought = b, refund = r, paid = 1.0))
            assertFalse("$k $b", "${c.title} ${c.what} ${c.todo}".contains(Regex("[\u2013\u2014]| - ")))
        }
    }

    // ---------------------------------------------------------------- the store

    @Test fun theStoreKeepsTheLastListWhenARefreshFails() = runBlocking {
        val fake = FakeOrganizerService()
        val store = OrganizerStore(fake)
        assertNull("nothing loaded yet", store.alerts)
        fake.alertsReply = WalletResult.Failure(FailureKind.Network)
        store.refreshAlerts()
        assertNull(store.alerts)
        assertEquals(WalletMessages.forFailure(FailureKind.Network), store.alertsError)

        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused)))
        store.refreshAlerts()
        assertEquals(listOf(refused) to null, store.alerts to store.alertsError)

        fake.alertsReply = WalletResult.Failure(FailureKind.Network)
        store.refreshAlerts()
        assertEquals(listOf(refused) to WalletMessages.forFailure(FailureKind.Network), store.alerts to store.alertsError)
    }

    @Test fun aPersonWhoIsNoLongerASuperAdminSeesNothing() = runBlocking {
        val fake = FakeOrganizerService()
        val store = OrganizerStore(fake)
        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused)))
        store.refreshAlerts()
        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = false, code = "NOT_ADMIN"))
        store.refreshAlerts()
        assertNull(store.alerts)
        assertEquals("Only RAVERS.IN super admins can see payment alerts.", store.alertsError)

        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused)))
        store.refreshAlerts()
        store.signedOut()
        assertEquals(null to null, store.alerts to store.alertsError)
    }

    @Test fun markingAndUndoingReloadTheList() = runBlocking {
        val fake = FakeOrganizerService()
        val store = OrganizerStore(fake)
        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused.copy(state = "sorted"))))
        assertNull(store.setAlertSorted(7, true))
        assertEquals(listOf(7L to true), fake.alertSets)
        assertEquals("sorted", store.alerts!!.single().state)
        assertNull(store.setAlertSorted(7, false))
        assertEquals(7L to false, fake.alertSets.last())
    }

    @Test fun aRefundThatStartedMeanwhileIsToldAndShown() = runBlocking {
        val fake = FakeOrganizerService()
        val store = OrganizerStore(fake)
        fake.alertSetReply = WalletResult.Approved(SpendResult(ok = false, code = "REFUND_ON_ITS_WAY"))
        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused.copy(state = "on_its_way"))))
        assertEquals("This money is already going back to the buyer. Don't send it again.", store.setAlertSorted(7, true))
        assertEquals("the list is loaded again", "on_its_way", store.alerts!!.single().state)
    }

    @Test fun aFailedMarkSaysSoAndChangesNothing() = runBlocking {
        val fake = FakeOrganizerService()
        val store = OrganizerStore(fake)
        fake.alertsReply = WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused)))
        store.refreshAlerts()
        fake.alertSetReply = WalletResult.Failure(FailureKind.Network)
        assertEquals(WalletMessages.forFailure(FailureKind.Network), store.setAlertSorted(7, true))
        assertEquals(listOf(refused), store.alerts)
        fake.alertSetReply = WalletResult.Approved(SpendResult(ok = false, code = "NOT_FOUND"))
        assertEquals("That payment wasn't found.", store.setAlertSorted(7, true))
        fake.alertSetReply = WalletResult.Approved(SpendResult(ok = false, code = "NOT_ADMIN"))
        assertEquals("Only RAVERS.IN super admins can see payment alerts.", store.setAlertSorted(7, true))
    }

    /** A slow refresh that was asked for before a payment was marked must not put the old list back. */
    @Test fun anOlderAnswerDoesNotReplaceANewerOne() = runBlocking {
        val slow = CompletableDeferred<WalletResult<PaymentAlertList>>()
        var calls = 0
        val service = object : OrganizerServicing by FakeOrganizerService() {
            override suspend fun paymentAlerts(): WalletResult<PaymentAlertList> =
                if (++calls == 1) slow.await() else WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused.copy(state = "sorted"))))
        }
        val store = OrganizerStore(service)
        val poll = launch(start = CoroutineStart.UNDISPATCHED) { store.refreshAlerts() }
        store.refreshAlerts()
        slow.complete(WalletResult.Approved(PaymentAlertList(ok = true, alerts = listOf(refused))))
        poll.join()
        assertEquals(2, calls)
        assertEquals("sorted", store.alerts!!.single().state)
    }

    @Test fun datesAreShort() {
        val at = Instant.parse("2026-12-20T09:12:00Z")
        assertEquals("20 Dec, " + Fmt.time(at), alertTime("2026-12-20T09:12:00+00:00"))
        assertNull(alertTime("?"))
    }
}

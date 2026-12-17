package com.ravers.app.walletcore

import com.ravers.app.core.wallet.PartySales
import com.ravers.app.core.wallet.SalesDay
import com.ravers.app.core.wallet.SalesTier
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.features.organizer.capacityTotals
import com.ravers.app.features.organizer.orderAgo
import com.ravers.app.features.organizer.salesBars
import com.ravers.app.features.organizer.salesChartEnd
import com.ravers.app.features.organizer.tierLeftLabel
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The sales dashboard's numbers: chart days, chart end, capacity and labels, and the server reply. */
class SalesViewTest {
    private val today = LocalDate.parse("2026-12-15")

    @Test fun barsFillEmptyDays() {
        val bars = salesBars(listOf(SalesDay("2026-12-14", 3, 3000), SalesDay("2026-11-01", 9, 9)), today, count = 3)
        assertEquals(listOf("2026-12-13", "2026-12-14", "2026-12-15"), bars.map { it.day.toString() })
        assertEquals(listOf(0, 3, 0), bars.map { it.tickets })
    }

    @Test fun chartEndsTodayUntilThePartyIsOver() {
        val days = listOf(SalesDay("2026-11-27", 6, 1))
        assertEquals(today, salesChartEnd(days, today, Instant.parse("2026-12-25T12:30:00Z")))
        assertEquals(LocalDate.parse("2026-11-28"), salesChartEnd(days, today, Instant.parse("2026-11-28T15:30:00Z")))
        assertEquals(today, salesChartEnd(days, today, null))
    }

    @Test fun capacityAndLabels() {
        val tiers = listOf(SalesTier("a", "A", 100, 10, sold = 10), SalesTier("b", "B", 50, 40, sold = 5), SalesTier("old", "Old", sold = 2))
        assertEquals(15 to 50, capacityTotals(tiers))
        assertEquals("Sold out", tierLeftLabel(tiers[0]))
        assertEquals("35 left", tierLeftLabel(tiers[1]))
        assertEquals(null, tierLeftLabel(tiers[2]))
    }

    @Test fun ago() {
        val now = Instant.parse("2026-12-15T12:00:00Z")
        assertEquals("Just now", orderAgo(now - 20.minutes / 60, now))
        assertEquals("5 min ago", orderAgo(now - 5.minutes, now))
        assertEquals("3 h ago", orderAgo(now - 3.hours, now))
        assertEquals("Yesterday", orderAgo(now - 30.hours, now))
    }

    @Test fun decodesTheServerReply() {
        val body = """{"ok": true, "days": [{"day": "2026-11-27", "orders": 2, "revenue": 14994, "tickets": 6}], "party": "evt-void-frequency",
            "tiers": [{"id": "deck", "held": 0, "name": "VIP Deck", "sold": 6, "price": 2499, "revenue": 14994, "capacity": 12, "checked_in": 6}],
            "orders": 2, "recent": [{"at": "2026-11-27T10:47:40.351038+00:00", "tier": "VIP Deck", "used": true, "total": 12495, "quantity": 5}],
            "revenue": 14994, "tickets": 6, "checked_in": 6, "pending_tickets": 0, "refunded_amount": 0, "refunded_tickets": 0}"""
        val s = WalletJson.decodeFromString(PartySales.serializer(), body)
        assertEquals(14994L, s.revenue)
        assertEquals(12, s.tiers[0].capacity)
        assertEquals(5, s.recent[0].quantity)
        assertEquals(true, s.recent[0].used)
    }
}

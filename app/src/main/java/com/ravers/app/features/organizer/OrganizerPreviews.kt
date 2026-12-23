package com.ravers.app.features.organizer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.PartySales
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.SalesTier
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate

// Organizer previews (direction 2b). Black, 360dp wide. Hand-built from the screens' own pieces: the real screens
// read the session's organizer store and party list, which a preview has none of.

private const val BLACK = 0xFF000000

private val previewAdmins = listOf(
    AdminTotal("u1", email = "asha@example.com", name = "Asha Kulkarni", total = 18_400, receipts = 92, isPartyAdmin = true, checkedIn = 61, canEdit = true, isOrganizer = true),
    AdminTotal("u2", email = "rohan@example.com", name = "Rohan Mehta", total = 9_250, receipts = 41, isPartyAdmin = true, checkedIn = 23, canEdit = true),
    AdminTotal("u3", email = "old@example.com", name = "A long former team member name", total = 1_200, receipts = 6, checkedIn = 0),
)

private fun board(): List<BoardParty> {
    val now = Clock.System.now()
    val tonight = PartyTotals(1, "void-frequency", "Void Frequency at The Warehouse, All Night Long", status = "open", total = 28_850, admitted = 84, expected = 212, admins = previewAdmins)
    val upcoming = PartyTotals(2, "low-end-theory", "Low End Theory", status = "open", total = 4_100, admitted = 0, expected = 96, admins = previewAdmins.take(1))
    return listOf(
        BoardParty("1", 1, "void-frequency", tonight.name, now.minus(1.hours), now.plus(6.hours), "The Warehouse, Pune", "published", tonight, PartyPhase.Tonight),
        BoardParty("2", 2, "low-end-theory", upcoming.name, now.plus(9.days), null, "Kitty Su, Mumbai", "published", upcoming, PartyPhase.Upcoming),
        BoardParty("3", null, "untitled", "Sunrise Session", now.plus(30.days), null, null, "draft", null, PartyPhase.Draft),
    )
}

/** The party board: top bar, Create party, then each phase's head and outlined cards. */
@Composable
private fun OrganizerBoardPreview() {
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = {}, title = "Organizer")
        LazyColumn(
            contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            item { RvButton("Create party", onClick = {}, leadingSymbol = "rv.add", variant = RvButtonVariant.Outline) }
            board().groupBy { it.phase }.forEach { (phase, parties) ->
                item { RvSectionHeader(phaseTitle(phase), top = RvSpace.l, bottom = 0.dp) }
                parties.forEach { p ->
                    item {
                        BoardCard(
                            p,
                            onNow = isOnNow(p, Clock.System.now()),
                            onOpen = {},
                            onEdit = {},
                            onCheckIn = p.eid?.let { { } },
                            onTake = p.eid?.let { { } },
                            onSales = p.eid?.let { { } },
                            onDelete = {},
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "Organizer board, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewOrganizerBoard() = OrganizerBoardPreview()

@Preview(name = "Organizer board, 200% font", widthDp = 360, heightDp = 2400, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewOrganizerBoardLargeFont() = OrganizerBoardPreview()

/** A party's team and its sales: the team list card, then the sales hero, chart and pass list. */
@Composable
private fun TeamAndSalesPreview() {
    val today = LocalDate(2026, 12, 17)
    val sales = PartySales(
        ok = true, orders = 141, tickets = 212, revenue = 169_400, checkedIn = 84, pendingTickets = 3,
        tiers = listOf(
            SalesTier("early", "Early bird", price = 599, capacity = 80, sold = 80, revenue = 47_920),
            SalesTier("phase1", "Main Floor, Phase 1", price = 799, capacity = 150, sold = 132, revenue = 105_468, held = 3),
        ),
    )
    val bars = (0 until SALES_CHART_DAYS).map { back ->
        SalesBar(LocalDate.fromEpochDays(today.toEpochDays() - (SALES_CHART_DAYS - 1 - back)), tickets = listOf(0, 4, 9, 2, 0, 14, 21, 6, 11, 3)[back % 10], revenue = 0)
    }
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = {}, title = "Party")
        LazyColumn(
            contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            item { RvSectionHeader("Team", subtitle = "Payments taken and guests let in by each member.", top = 0.dp, bottom = 0.dp) }
            item {
                RvMenuCard {
                    previewAdmins.forEachIndexed { i, a ->
                        if (i > 0) RvDivider()
                        AdminRow(rank = i + 1, admin = a, you = i == 0, onRemove = if (i == 1) ({}) else null, edit = editControl(a, manage = true), canEdit = a.canEdit)
                    }
                }
            }
            item { SalesHero(sales) }
            item { SalesChart(bars) }
            item { RvSectionHeader("By pass", top = RvSpace.l, bottom = 0.dp) }
            item { TierList(sales.tiers) }
        }
    }
}

@Preview(name = "Organizer team and sales, 360 x 640", widthDp = 360, heightDp = 1500, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewTeamAndSales() = TeamAndSalesPreview()

@Preview(name = "Organizer team and sales, 200% font", widthDp = 360, heightDp = 3000, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewTeamAndSalesLargeFont() = TeamAndSalesPreview()

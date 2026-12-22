package com.ravers.app.features.party

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ravers.app.app.AppTab
import com.ravers.app.app.BarBottomGap
import com.ravers.app.app.BarHeight
import com.ravers.app.app.FluidTabBar
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTierTile
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace

// Party feed and detail previews (direction 2b). Black, 360dp wide.

private const val BLACK = 0xFF000000

/** Curated parties renamed in Title case, so the previews show what organizer-typed names look like. */
private fun previewEvents(): List<Event> = curatedEvents().take(2).mapIndexed { i, e ->
    e.copy(name = if (i == 0) "Void Frequency" else "Bassment 004")
}

/**
 * The end of the Party feed on a 360 x 640 phone, scrolled to the bottom: the last card, then the
 * sign-off, which must sit fully above the floating bar (the list pads its end by [LocalTabBarInset]).
 */
@Preview(name = "Party feed end, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartyFeedEnd() {
    val events = previewEvents()
    // The feed's last item: the list settles with the sign-off resting on the bar's inset.
    val state = rememberLazyListState(initialFirstVisibleItemIndex = events.size + 1)
    // No gesture inset in a preview: the bar's inset is its height plus its bottom gap.
    CompositionLocalProvider(LocalTabBarInset provides BarHeight + BarBottomGap) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(bottom = LocalTabBarInset.current),
            ) {
                item(key = "list-head") { RvSectionHeader("Coming up", Modifier.padding(horizontal = RvSpace.gutter)) }
                items(events, key = { it.id }) { e ->
                    PartyRowCard(
                        e,
                        isSaved = false,
                        onSave = {},
                        onClick = {},
                        modifier = Modifier
                            .padding(horizontal = RvSpace.gutter)
                            .padding(top = if (e == events.first()) 0.dp else RvSpace.xl),
                    )
                }
                item(key = "sign-off") { PartySignOff() }
            }
            FluidTabBar(
                tabs = AppTab.entries,
                selection = AppTab.Party,
                onSelect = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** Top of the feed with a pass: the tonight card (filled), date segmented control and genre chips. */
@Preview(name = "Party feed top, tonight card", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartyFeedTop() {
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(vertical = RvSpace.l)) {
        TonightCard(
            soon = "Tomorrow",
            date = "Sat 28 Nov, 9 PM",
            title = "Void Frequency",
            admits = 3,
            tokensLeft = 1400,
            onOpen = {},
            onShowPass = {},
            onPay = {},
            modifier = Modifier.padding(horizontal = RvSpace.gutter),
        )
        WhenSegmented(PartyWhen.TODAY, onSelect = {}, modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l))
        androidx.compose.foundation.layout.Row(
            Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap),
        ) {
            GenreChip("All", selected = true) {}
            GenreChip("Techno", selected = false) {}
            GenreChip("House", selected = false) {}
        }
    }
}

/** Tonight card with the wallet off (or nothing left): "Show pass" only, no token amount. */
@Preview(name = "Tonight card, no tokens", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewTonightCardNoTokens() {
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(vertical = RvSpace.l)) {
        TonightCard(
            date = "Fri 4 Dec, 10 PM",
            title = "Bassment 004",
            admits = 1,
            tokensLeft = null,
            onOpen = {},
            onShowPass = {},
            onPay = null,
            modifier = Modifier.padding(horizontal = RvSpace.gutter),
        )
    }
}

/** Top of the feed without a pass: the group pass promise card with its feature tags. */
@Preview(name = "Party feed top, promise card", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartyPromise() {
    Column(
        Modifier.fillMaxWidth().background(Rv.Background).padding(vertical = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        FeatureCard(DeckFeature.GroupPass, modifier = Modifier.padding(horizontal = RvSpace.gutter))
    }
}

/** Night tab: the venue thumbnail (drawn state; the draw-in runs on device). */
@Preview(name = "Venue thumbnail", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewVenueThumb() {
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(RvSpace.gutter)) {
        VenueThumb(WarehouseRoom, onOpen = {}, play = false)
    }
}

/** A party card at 200% font: a long Title case name wraps to two lines, then ends in an ellipsis. */
@Preview(name = "Party card, 200% font", widthDp = 360, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartyCardLargeFont() {
    val e = previewEvents().first().copy(name = "Thiruvananthapuram Warehouse Sessions All Night Long")
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(RvSpace.gutter)) {
        PartyRowCard(e, isSaved = true, onSave = {}, onClick = {})
    }
}

/** Party detail pieces on the page and in the sheet: outlined pass rows with Buy (the one red pill), filled tier tiles. */
@Preview(name = "Party detail passes", widthDp = 360, heightDp = 900, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartyDetailPasses() {
    val e = curatedEvents().first()
    Column(
        Modifier
            .fillMaxSize()
            .background(Rv.Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RvSpace.gutter),
    ) {
        PassChooser(passes = e.passes, plan = null, pickedId = "pit", onPick = {}, onBuy = {}, busy = false, modifier = Modifier.padding(top = RvSpace.xl))
        Box(Modifier.padding(top = RvSpace.xl).fillMaxWidth().background(Rv.Surface1).padding(RvSpace.l)) {
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                RvTierTile("Front Pit", "₹1,299", selected = true, onClick = {}, availability = "30 left")
                RvTierTile("VIP Deck", "₹2,499", selected = false, onClick = {}, availability = "Sold out", enabled = false)
            }
        }
    }
}

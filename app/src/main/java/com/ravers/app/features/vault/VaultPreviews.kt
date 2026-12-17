package com.ravers.app.features.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.ravers.app.app.AppTab
import com.ravers.app.app.BarBottomGap
import com.ravers.app.app.BarHeight
import com.ravers.app.app.FluidTabBar
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvOrderCard
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace

// Vault previews (direction 3 on the 2b look). Black, 360dp wide.

private const val BLACK = 0xFF000000

/**
 * Empty Vault on a 360 × 640 phone, Passes segment: "Vault" with the token pill, the outlined
 * segmented control (Passes, Rave Tokens, Cart, Orders), the empty state that explains the crew QR
 * with a red "Find a party" (switches to the Party tab), then the Rave Tokens hero with both buttons
 * Outline (no pass yet). The list pads its end by [LocalTabBarInset], so nothing sits under the floating bar.
 */
@Preview(name = "Vault empty, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewVaultEmpty() {
    VaultEmptyScreen()
}

/** The same screen at 200% font, tall enough to show every block: segments wrap, hero buttons stack. */
@Preview(name = "Vault empty, 200% font", widthDp = 360, heightDp = 1900, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewVaultEmptyLargeFont() {
    VaultEmptyScreen()
}

/**
 * The Rave Tokens hero in its other states: loading (skeleton, never 0), no tokens left with a pass
 * (Pay disabled, Load is red), a pass and tokens (Pay is red), couldn't load (with "Try again").
 */
@Preview(name = "Rave Tokens hero states", widthDp = 360, heightDp = 1200, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewTokensHeroStates() {
    Column(
        Modifier.fillMaxSize().background(Rv.Background).padding(RvSpace.gutter),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        RaveTokensHero(tokensLeft = null, onPay = {}, onLoad = {})
        RaveTokensHero(tokensLeft = 0, onPay = {}, onLoad = {})
        RaveTokensHero(tokensLeft = 1240, onPay = {}, onLoad = {})
        RaveTokensHero(tokensLeft = null, failed = true, onPay = {}, onLoad = {}, onRetry = {})
    }
}

@Composable
private fun VaultEmptyScreen() {
    // No gesture inset in a preview: the bar's inset is its height plus its bottom gap.
    CompositionLocalProvider(LocalTabBarInset provides BarHeight + BarBottomGap) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            Column(Modifier.fillMaxSize()) {
                // On Passes the hero shows the amount, so the header pill is hidden (as in VaultView).
                RvRootTopBar(title = "Vault")
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = RvSpace.gutter,
                        end = RvSpace.gutter,
                        top = RvSpace.s,
                        bottom = RvSpace.xxl + LocalTabBarInset.current,
                    ),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    item(key = "segments") {
                        RvSegmented(visibleVaultTabs(walletEnabled = true).map { it.title }, selectedIndex = 0, onSelect = {})
                    }
                    item(key = "passes-empty") { PassesEmptyState(onFindParty = {}) }
                    item(key = "tokens-hero") { RaveTokensHero(tokensLeft = 1240, hasPass = false, onPay = {}, onLoad = {}) }
                }
            }
            FluidTabBar(
                tabs = AppTab.entries,
                selection = AppTab.Vault,
                onSelect = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * Orders and cart at 200% font on a 360 phone: the order card moves its price under the order id so
 * the title keeps two readable lines; the cart card wraps its price under the stepper.
 */
@Preview(name = "Vault cards, 200% font", widthDp = 360, heightDp = 1100, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewVaultCardsLargeFont() {
    VaultCards()
}

/** The same cards at 100%: price on the right of the order row, stepper and price on one line. */
@Preview(name = "Vault cards", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewVaultCards() {
    VaultCards()
}

@Composable
private fun VaultCards() {
    Column(
        Modifier.fillMaxSize().background(Rv.Background).verticalScroll(rememberScrollState()).padding(RvSpace.gutter),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        RvOrderCard(
            title = "Bassline Tech Hoodie · L ×2",
            status = "On the way · 1 Dec 2026",
            orderId = "Order 4F21A9C0",
            imageName = "hoody",
            stepsDone = 2,
            trailing = { Price(6998) },
        )
        VaultItemCard(
            VaultItem("preview-item", Product("p-a", "Signal Cap", "HEADWEAR", 1999, null, true, "cap"), size = "M", quantity = 2),
            enabled = true,
            onIncrement = {},
            onDecrement = {},
            onRemove = {},
        )
    }
}

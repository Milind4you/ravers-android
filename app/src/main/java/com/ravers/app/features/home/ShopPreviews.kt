package com.ravers.app.features.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.ProductCard
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvOrderCard
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace

// Shop, product and order previews (direction 2b). Black, 360dp wide.

private const val BLACK = 0xFF000000

/** The flagship as a still image (the real one may be a video, which previews can't play). */
private val previewHero = Product(
    id = "preview-hero", name = "BASSLINE TECH HOODIE", category = "HOODIES", price = 3499, compareAtPrice = 4000,
    isPartnerKey = true, imageName = "hoody",
    description = "Matte technical shell with crimson zip pulls. Built for basements that run cold until the floor fills.",
)

private val previewCatalog = listOf(
    Product("p-a", "Signal Cap", "HEADWEAR", 1999, null, true, "cap"),
    Product("p-b", "RAVERSIN Tee", "T-SHIRTS", 2499, null, false, "t-shirt"),
    Product("p-c", "Bomber Jacket", "JACKETS", 5499, null, true, "jacket"),
    Product("p-d", "Cargo Pants", "BOTTOMS", 3599, null, false, "jeans"),
)

/** Top of Shop on a 360 × 640 phone: title with Saved (dot: items saved) and Cart (dot), the flagship card, the shelf head. */
@Preview(name = "Shop top, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewShopTop() {
    Column(Modifier.fillMaxSize().background(Rv.Background).verticalScroll(rememberScrollState())) {
        RvRootTopBar(title = "Shop") {
            RvHeaderIconButton(RvIcons.Save, "Wishlist", onClick = {}, dot = true, dotDescription = "2 saved")
            RvHeaderIconButton(RvIcons.Cart, "Cart", onClick = {}, dot = true, dotDescription = "1 item")
        }
        DropHero(previewHero, onOpen = {}, modifier = Modifier.padding(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s))
        RvSectionHeader("Just dropped", Modifier.padding(horizontal = RvSpace.gutter))
        LazyRow(
            contentPadding = PaddingValues(horizontal = RvSpace.gutter),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            items(previewCatalog, key = { it.id }) { p ->
                ProductCard(p, Modifier.width(168.dp), onClick = {}, isWishlisted = p.id == "p-a", onToggleWishlist = {})
            }
        }
    }
}

/**
 * The end of Shop on a 360 × 640 phone, scrolled to the bottom: the catalog head and chips, the last
 * grid row, then the sign-off, which must sit fully above the floating bar (the list pads its end by
 * [LocalTabBarInset]).
 */
@Preview(name = "Shop end, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewShopEnd() {
    val rows = previewCatalog.chunked(2)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = rows.size + 2)
    // No gesture inset in a preview: the bar's inset is its height plus its bottom gap.
    CompositionLocalProvider(LocalTabBarInset provides BarHeight + BarBottomGap) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(bottom = LocalTabBarInset.current),
            ) {
                item(key = "catalog-header") { CatalogHeader("4 pieces") }
                item(key = "chips") {
                    CategoryChips(listOf("All", "Headwear", "T-shirts", "Hoodies"), 0, Modifier.padding(top = RvSpace.xs, bottom = RvSpace.l)) {}
                }
                items(rows, key = { "row-${it.first().id}" }) { pair ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.xl),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                    ) {
                        pair.forEach { ProductCard(it, Modifier.weight(1f), onClick = {}, isWishlisted = false, onToggleWishlist = {}) }
                    }
                }
                item(key = "sign-off") { ShopSignOff() }
            }
            FluidTabBar(
                tabs = AppTab.entries,
                selection = AppTab.Home,
                onSelect = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** The flagship card at 200% font: the name wraps to two lines then ends in an ellipsis; the price row keeps "See the drop". */
@Preview(name = "Flagship card, 200% font", widthDp = 360, heightDp = 900, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewHeroLargeFont() {
    // Scrolled to the end (on a short device screen too), so the price row is in view.
    Column(Modifier.fillMaxSize().background(Rv.Background).verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(RvSpace.gutter)) {
        DropHero(previewHero.copy(name = "Bassline Technical Hoodie Matte Crimson Edition"), onOpen = {})
    }
}

/** Product tiles (24 frame, hairline ring, pills 8 in) and an outlined order card, as on Vault. */
@Preview(name = "Product and order cards", widthDp = 360, heightDp = 760, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCards() {
    Column(
        Modifier.fillMaxSize().background(Rv.Background).padding(RvSpace.gutter),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            ProductCard(previewHero, Modifier.weight(1f), onClick = {}, isWishlisted = true, onToggleWishlist = {}, stockLabel = "Only M left")
            ProductCard(previewCatalog[1], Modifier.weight(1f), onClick = {}, isWishlisted = false, onToggleWishlist = {})
        }
        RvOrderCard(
            title = "Bassline Tech Hoodie · L",
            status = "On the way · 1 Dec",
            orderId = "Order 4F21A9C0",
            imageName = "hoody",
            stepsDone = 2,
            trailing = { Price(3499) },
        )
    }
}

/** Product page action bar: Add to cart the bone pill, then Buy now, the one red pill, at the end. */
@Preview(name = "Product actions", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewProductActions() {
    Row(
        Modifier.fillMaxWidth().background(Rv.Background).padding(RvSpace.gutter),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        RvButton("Add to cart", {}, Modifier.weight(1f), variant = RvButtonVariant.Secondary)
        RvButton("Buy now", {}, Modifier.weight(1f))
    }
}

package com.ravers.app.features.home

import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.LocalTour
import com.ravers.app.core.components.LocalTabBarInset
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.AppTab
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.AppVideos
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.LoopVideo
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.ProductCard
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvProductCard
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvSignOff
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.SignOffCopy
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.components.trailingFade
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.planner.PlannerButtonScroll
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wishlist.WishlistView

/** Width of a "Just dropped" shelf card; catalog cards split the row in two. */
private val ShelfCardWidth = 168.dp

/**
 * Shop (2b). Tab-root bar with the wordmark and the Saved and Cart round buttons (a red dot on each when it
 * holds something; the count is spoken, never shown). Then the flagship drop, its loop running
 * edge to edge into the black page, the "Just dropped" shelf and the catalog under 2b section heads: one row of
 * category chips (bone when selected, never red) over a two-column grid of product cards (4:5,
 * radius 24 with a hairline ring, name and price). The page ends on the sign-off, padded clear
 * of the floating bar. Images show a Surface 2 matte while they load.
 */
@Composable
fun HomeView() {
    val model = remember { HomeViewModel().apply { load() } }
    val wishlist = LocalWishlist.current
    val vault = LocalVault.current
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
    val session = LocalSession.current
    var showWishlist by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf(HomeViewModel.ALL) }
    val products = model.filtered(category)
    val listState = rememberLazyListState()
    val haptics = rememberHaptics()
    PlannerButtonScroll(session.planner, AppTab.Home, listState)

    // The app tour lights up one heart: it brings the shelf into view, and goes back to the top for its last step.
    val tour = LocalTour.current
    val tourAt = tour?.step?.spot
    var tourDrop by remember { mutableStateOf<Product?>(null) }
    val dropsState = rememberLazyListState()
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.getTop(density)
    LaunchedEffect(tourAt) {
        if (tourAt == TourSpot.Heart) {
            val drop = tourDrop ?: model.newDrops.firstOrNull { !wishlist.contains(it) } ?: model.newDrops.firstOrNull()
            tourDrop = drop
            delay(400)
            listState.animateScrollToItem(if (model.heroProduct != null) 2 else 1, -(statusBar + with(density) { 48.dp.roundToPx() }))
            dropsState.animateScrollToItem(model.newDrops.indexOf(drop).coerceAtLeast(0))
        }
        if (tourAt == TourSpot.Button) listState.animateScrollToItem(0)
    }
    fun toggleDrop(drop: Product) {
        haptics.tick()
        if (tour == null || tourAt != TourSpot.Heart || drop.id != tourDrop?.id) { wishlist.toggle(drop); return }
        // The tour never takes away something you saved yourself, and it clears its own save at the end.
        if (!wishlist.contains(drop)) {
            wishlist.toggle(drop)
            tour.atEnd { wishlist.remove(drop) }
        }
        tour.pressed(TourSpot.Heart)
    }

    // A product opened from the wishlist can jump to the Vault; don't leave the cover over it.
    LaunchedEffect(session.selectedTab) { if (session.selectedTab != AppTab.Home) showWishlist = false }

    fun open(product: Product, imageKey: String = "product-image-${product.id}") =
        nav.push(Route.ProductDetail(product, model.catalog.filter { it.id != product.id }, imageKey))

    val chipTitles = model.categories.map { it.title.displayCase() }
    val selectedChip = model.categories.indexOfFirst { it.id == category }.coerceAtLeast(0)

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // The sign-off adds its own 48 below; the inset keeps it clear of the floating bar.
            contentPadding = PaddingValues(bottom = LocalTabBarInset.current),
        ) {
            item(key = "top", contentType = "top") {
                RvRootTopBar(title = "Shop", logo = true, plannerSlot = true) {
                    // Saved: the outline heart with a dot once anything is saved; the count is spoken.
                    RvHeaderIconButton(
                        RvIcons.Save,
                        contentDescription = "Wishlist",
                        onClick = { showWishlist = true },
                        dot = wishlist.count > 0,
                        dotDescription = "${wishlist.count} saved",
                    )
                    RvHeaderIconButton(
                        RvIcons.Cart,
                        contentDescription = "Cart",
                        onClick = { appNav.showVault(VaultTab.Holding) },
                        dot = vault.count > 0,
                        dotDescription = Fmt.count(vault.count, "item"),
                    )
                }
            }

            model.heroProduct?.let { hero ->
                item(key = "hero", contentType = "hero") {
                    DropHero(hero, onOpen = { open(hero) })
                }
            }

            if (model.newDrops.isNotEmpty()) {
                item(key = "drops-header", contentType = "header") {
                    RvSectionHeader("Just dropped", Modifier.padding(horizontal = RvSpace.gutter))
                }
                item(key = "drops", contentType = "shelf") {
                    LazyRow(
                        state = dropsState,
                        contentPadding = PaddingValues(horizontal = RvSpace.gutter),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                    ) {
                        items(model.newDrops, key = { it.id }, contentType = { "drop" }) { drop ->
                            // Its own picture key: the same product is in the catalog below, under the usual one.
                            val imageKey = "drop-image-${drop.id}"
                            RvProductCard(
                                name = Fmt.displayName(drop.name),
                                price = drop.price,
                                imageName = drop.imageName,
                                modifier = Modifier.width(ShelfCardWidth),
                                compareAt = drop.compareAtPrice,
                                sharedElementKey = imageKey,
                                isSaved = wishlist.contains(drop),
                                onToggleSave = { toggleDrop(drop) },
                                onClick = { open(drop, imageKey) },
                                heartModifier = Modifier.tourSpot(TourSpot.Heart.takeIf { drop.id == tourDrop?.id }),
                            )
                        }
                    }
                }
            }

            item(key = "catalog-header", contentType = "header") {
                CatalogHeader(Fmt.count(products.size, "piece"))
            }
            item(key = "chips", contentType = "chips") {
                CategoryChips(
                    chipTitles,
                    selectedChip,
                    Modifier.padding(top = RvSpace.xs, bottom = RvSpace.l),
                ) { i -> category = model.categories[i].id }
            }
            if (products.isEmpty()) {
                item(key = "empty-catalog", contentType = "empty") {
                    RvEmptyState(
                        "rv.shop",
                        "Nothing in this category yet",
                        "New pieces land with every drop.",
                        actionTitle = "Show all",
                        onAction = { category = HomeViewModel.ALL },
                    )
                }
            } else {
                itemsIndexed(products.chunked(2), key = { _, pair -> "catalog-${pair.first().id}" }, contentType = { _, _ -> "row" }) { _, pair ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = RvSpace.gutter)
                            .padding(bottom = RvSpace.xl),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                    ) {
                        pair.forEach { product ->
                            ProductCard(
                                product,
                                Modifier.weight(1f),
                                onClick = { open(product) },
                                isWishlisted = wishlist.contains(product),
                                onToggleWishlist = { haptics.tick(); wishlist.toggle(product) },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            item(key = "sign-off", contentType = "sign-off") {
                ShopSignOff()
            }
        }
        // Nothing may run under the status bar once the list scrolls.
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(Rv.Background),
        )
    }

    FullScreenCover(showWishlist, onDismiss = { showWishlist = false }) {
        WishlistView(onDismiss = { showWishlist = false })
    }
}

/** Category filter: one row of single-choice chips from the margin, fading at the trailing edge. */
@Composable
internal fun CategoryChips(titles: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .trailingFade()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = RvSpace.gutter)
            .semantics { selectableGroup() },
        horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap),
    ) {
        titles.forEachIndexed { i, title ->
            SelectChip(title, selected = i == selected, role = Role.RadioButton) { onSelect(i) }
        }
    }
}

/**
 * "The catalog" head with the live piece count on the right. Same metrics as [RvSectionHeader]
 * (Title style, 48 row, 24 above, 4 below) so it lines up with "Just dropped". The count is not an
 * action, so it is a polite live region rather than the header's text action.
 */
@Composable
internal fun CatalogHeader(count: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = RvSpace.gutter)
            .padding(top = RvSpace.xl, bottom = RvSpace.xs)
            .heightIn(min = RvSpace.touch),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "The catalog",
            style = RvType.title,
            color = Rv.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Text(
            count,
            style = RvType.label.copy(fontFeatureSettings = "tnum"),
            color = Rv.TextMuted,
            maxLines = 1,
            modifier = Modifier
                .padding(start = RvSpace.m)
                .clearAndSetSemantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = count
                },
        )
    }
}

/**
 * The flagship drop at the top of Shop: no card. The square loop runs across the full width and
 * fades into the black page on every side ([LoopVideo]), then morphs into the product page. Under it,
 * on the page margin: the "Flagship drop" eyebrow,
 * the name in Display M as stored, the line about it, then the price with "See the drop". The
 * whole block opens the product and scales a touch on press (static under reduced motion).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DropHero(product: Product, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val name = Fmt.displayName(product.name)
    val shape = RvRadius.shapeCard
    Column(
        modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Open $name", pressedScale = 0.985f, focusShape = shape, onClick = onOpen),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val media = Modifier.fillMaxSize().rvSharedElement("product-image-${product.id}", shape)
            val video = AppVideos.resource(product.imageName)
            if (video != null) {
                LoopVideo(video, poster = product.imageName, modifier = media, contentDescription = "$name, the flagship drop")
            } else {
                RvImage(product.imageName, media, contentDescription = "$name, the flagship drop")
            }
        }
        Column(Modifier.padding(horizontal = RvSpace.gutter)) {
            RvEyebrow("Flagship drop")
            Text(
                name,
                style = RvType.displayM,
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = RvSpace.m).semantics { heading() },
            )
            product.description?.let {
                Text(
                    it,
                    style = RvType.labelRegular,
                    color = Rv.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = RvSpace.s),
                )
            }
            // Flow, not Row: at large font sizes "See the drop" moves under the price instead of
            // squeezing the struck compare-at price into a sliver.
            FlowRow(
                Modifier.fillMaxWidth().padding(top = RvSpace.l),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                Price(product.price, Modifier.align(Alignment.CenterVertically).padding(end = RvSpace.m), compareAt = product.compareAtPrice)
                Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                    Text("See the drop", style = RvType.labelStrong, color = Rv.Text, maxLines = 1)
                    Icon(RvIcons.ChevronRight, null, tint = Rv.TextMuted, modifier = Modifier.padding(start = RvSpace.xs).size(16.dp))
                }
            }
        }
    }
}

/** The Shop's closing sign-off (2b): 64 above, the shared lines, tagline and wordmark, 48 above the bar's inset. */
@Composable
internal fun ShopSignOff(modifier: Modifier = Modifier) {
    RvSignOff(SignOffCopy.lines, SignOffCopy.tagline, modifier.padding(horizontal = RvSpace.gutter))
}

/** Category chip labels: "T-SHIRTS" → "T-shirts"; mixed-case labels are left alone. Product names show as stored. */
private fun String.displayCase(): String {
    val letters = filter { it.isLetter() }
    // Model codes such as "SIN-1" keep their capitals.
    if (letters.isEmpty() || letters.any { it.isLowerCase() } || any { it.isDigit() }) return this
    return lowercase().replaceFirstChar { it.titlecase() }
}

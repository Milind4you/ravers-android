package com.ravers.app.features.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.app.AppTab
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.PartnerKeyTag
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.ProductCard
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TabHeader
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wishlist.WishlistView

/**
 * The store: an editorial hero drop, the "New drops" rail, a category filter and the
 * catalog grid. One lazy grid, so the whole page scrolls as one surface.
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

    // A product opened from the wishlist can jump to the Vault; don't leave the cover over it.
    LaunchedEffect(session.selectedTab) { if (session.selectedTab != AppTab.Home) showWishlist = false }

    fun open(product: Product) = nav.push(Route.ProductDetail(product, model.catalog.filter { it.id != product.id }))

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        TabHeader("RAVERS.IN", eyebrow = "// The store") {
            BadgedIconButton(
                symbol = if (wishlist.count > 0) "heart.fill" else "heart",
                count = wishlist.count,
                tint = if (wishlist.count > 0) Rv.Red else Rv.Text,
                label = if (wishlist.count > 0) "Wishlist, ${wishlist.count} saved" else "Wishlist",
            ) { showWishlist = true }
            BadgedIconButton(
                symbol = "bag",
                count = vault.count,
                label = if (vault.count > 0) "Vault, ${vault.count} items" else "Vault",
            ) { appNav.showVault(VaultTab.Holding) }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            state = rememberLazyGridState(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxl),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            model.heroProduct?.let { hero ->
                fullWidth("hero") { HeroDrop(hero) { open(hero) } }
            }
            if (model.newDrops.isNotEmpty()) {
                fullWidth("drops") {
                    Column(Modifier.padding(top = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        SectionHeader("New drops")
                        LazyRow(
                            Modifier.bleed(RvSpace.gutter),
                            contentPadding = PaddingValues(horizontal = RvSpace.gutter),
                            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                        ) {
                            items(model.newDrops, key = { it.id }) { drop ->
                                ProductCard(
                                    drop,
                                    Modifier.width(164.dp),
                                    onClick = { open(drop) },
                                    isWishlisted = wishlist.contains(drop),
                                    onToggleWishlist = { wishlist.toggle(drop) },
                                )
                            }
                        }
                    }
                }
            }
            fullWidth("filter") {
                Column(Modifier.padding(top = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader("Catalog", Modifier.weight(1f))
                        Text(
                            "${products.size.toString().padStart(2, '0')} ${if (products.size == 1) "PIECE" else "PIECES"}",
                            style = RvType.monoS,
                            color = Rv.TextDim,
                            modifier = Modifier.semantics {
                                liveRegion = LiveRegionMode.Polite
                                contentDescription = "${products.size} ${if (products.size == 1) "piece" else "pieces"}"
                            },
                        )
                    }
                    LazyRow(
                        Modifier.bleed(RvSpace.gutter),
                        contentPadding = PaddingValues(horizontal = RvSpace.gutter),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                    ) {
                        items(model.categories, key = { it.id }) { option ->
                            SelectChip(
                                option.title,
                                selected = category == option.id,
                                modifier = Modifier.heightIn(min = RvSpace.touch),
                            ) { category = option.id }
                        }
                    }
                }
            }
            if (products.isEmpty()) {
                fullWidth("empty") {
                    RvEmptyState(
                        "tshirt",
                        "Nothing here yet",
                        "This rack is empty for now. New pieces land with every drop.",
                        actionTitle = "SHOW EVERYTHING",
                        onAction = { category = HomeViewModel.ALL },
                    )
                }
            } else {
                items(products, key = { it.id }, contentType = { "product" }) { product ->
                    ProductCard(
                        product,
                        Modifier.animateItem(),
                        onClick = { open(product) },
                        isWishlisted = wishlist.contains(product),
                        onToggleWishlist = { wishlist.toggle(product) },
                    )
                }
            }
        }
    }

    FullScreenCover(showWishlist, onDismiss = { showWishlist = false }) {
        WishlistView(onDismiss = { showWishlist = false })
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.fullWidth(key: String, content: @Composable LazyGridItemScope.() -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key, content = content)

/** Lets a horizontal rail run edge to edge past the parent's [inset] gutter. */
private fun Modifier.bleed(inset: Dp): Modifier = layout { measurable, constraints ->
    val px = inset.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minWidth = constraints.minWidth + px * 2, maxWidth = constraints.maxWidth + px * 2),
    )
    layout(placeable.width - px * 2, placeable.height) { placeable.place(-px, 0) }
}

/** Header icon with a red count badge; the badge is folded into the spoken [label]. */
@Composable
private fun BadgedIconButton(symbol: String, count: Int, label: String, tint: Color = Rv.Text, onClick: () -> Unit) {
    Box {
        CircleIconButton(symbol, tint = tint, contentDescription = label, onClick = onClick)
        if (count > 0) {
            Text(
                if (count > 99) "99+" else "$count",
                style = RvType.monoS,
                color = Rv.OnRed,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-2).dp, y = 2.dp)
                    .sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                    .clip(RvRadius.pill)
                    .background(Rv.Red)
                    .border(1.5.dp, Rv.Background, RvRadius.pill)
                    .padding(horizontal = RvSpace.xs)
                    .clearAndSetSemantics {},
            )
        }
    }
}

/**
 * The flagship drop: a big 4:5 photo with a slowly drifting red bleed, the name in
 * Syne and a mono price. The photo morphs into the product page's hero.
 */
@Composable
private fun HeroDrop(product: Product, onOpen: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .aspectRatio(0.8f)
            .clip(RvRadius.shapeL)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, RvRadius.shapeL)
            .pressable(onClickLabel = "Open ${product.name}", pressedScale = 0.985f, onClick = onOpen),
    ) {
        RvImage(
            product.imageName,
            Modifier.fillMaxSize().rvSharedElement("product-image-${product.id}", RvRadius.shapeM),
            contentDescription = product.name,
        )
        Box(Modifier.fillMaxSize().signalBleed())
        Box(Modifier.fillMaxSize().background(RvGradient.imageScrim))
        Row(
            Modifier.fillMaxWidth().padding(RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Chip("Flagship drop", background = Rv.Red, color = Rv.OnRed)
            if (product.isPartnerKey) PartnerKeyTag()
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            Eyebrow(product.category, color = Rv.RedText)
            Text(
                product.name.uppercase(),
                style = RvType.displayL,
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            product.description?.let {
                Text(it, style = RvType.bodyS, color = Rv.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                Price(product.price, compareAt = product.compareAtPrice, style = RvType.price.copy(fontSize = RvType.titleL.fontSize))
                Spacer(Modifier.weight(1f))
                Eyebrow("Shop now →", color = Rv.Text)
            }
        }
    }
}

/**
 * A crimson bleed that drifts across the hero. The brush is built once per size in
 * [drawWithCache]; the animated offset is only read in the draw phase, so the hero
 * never recomposes or re-lays out per frame. Frozen under reduced motion.
 */
@Composable
private fun Modifier.signalBleed(): Modifier {
    val reduced = LocalReducedMotion.current
    val drift = if (reduced) null else rememberInfiniteTransition(label = "heroBleed").animateFloat(
        0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "drift",
    )
    return drawWithCache {
        val width = size.width
        val brush = Brush.linearGradient(
            0f to Color.Transparent,
            0.35f to Rv.RedDeep.copy(alpha = 0.16f),
            0.5f to Rv.Red.copy(alpha = 0.09f),
            0.65f to Rv.RedDeep.copy(alpha = 0.16f),
            1f to Color.Transparent,
            start = Offset.Zero,
            end = Offset(width * 2f, size.height),
        )
        val band = Size(width * 2f, size.height)
        onDrawBehind {
            val t = drift?.value ?: 0.5f
            translate(left = -width * t) { drawRect(brush, size = band) }
        }
    }
}

package com.ravers.app.features.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalVault
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.PartnerKeyTag
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvToast
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TopToast
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.rememberRvHaze
import com.ravers.app.core.components.rvHazeSource
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.checkout.CheckoutFlowView
import com.ravers.app.features.vault.VaultTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the "Added to Vault" toast stays up. */
private const val TOAST_MILLIS = 3500L

/**
 * Product page. The hero morphs from the tapped card; a frosted CTA bar floats over
 * the scrolling content. Products with sizes need one picked before adding or ordering.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProductDetailView(product: Product, related: List<Product> = emptyList()) {
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
    val vault = LocalVault.current
    val wishlist = LocalWishlist.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val haze = rememberRvHaze()
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current

    var selectedSize by rememberSaveable { mutableStateOf<String?>(null) }
    var sizeMissing by rememberSaveable { mutableStateOf(false) }
    var showCheckout by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    // Transient: never restored, so a recreated page can't come back stuck mid-add.
    var isAdding by remember { mutableStateOf(false) }
    var toastVisible by remember { mutableStateOf(false) }
    var toastTick by remember { mutableIntStateOf(0) }
    var barHeight by remember { mutableIntStateOf(0) }
    val shake = remember { Animatable(0f) }
    val sizeRequester = remember { BringIntoViewRequester() }

    val sizes = product.sizes.orEmpty()
    val specs = product.specs.orEmpty()
    val needsSize = sizes.isNotEmpty() && selectedSize == null
    val ctaEnabled = !isAdding && !vault.isBusy

    LaunchedEffect(toastTick) {
        if (toastTick == 0) return@LaunchedEffect
        toastVisible = true
        delay(TOAST_MILLIS)
        toastVisible = false
    }

    /** True when a size is picked (or not needed); otherwise flags the picker. */
    fun ensureSize(): Boolean {
        if (!needsSize) return true
        sizeMissing = true
        haptics.reject()
        scope.launch { sizeRequester.bringIntoView() }
        if (!reduced) {
            scope.launch {
                shake.snapTo(0f)
                for (x in listOf(-10f, 9f, -6f, 4f, -2f, 0f)) shake.animateTo(x, tween(45))
            }
        }
        return false
    }

    fun addToVault() {
        if (isAdding || !ensureSize()) return
        isAdding = true
        scope.launch {
            try {
                // Optimistic: confirm right away; the Vault already shows the item while the server saves it.
                haptics.confirm()
                toastTick++
                vault.add(product, selectedSize)
            } catch (e: Exception) {
                haptics.reject()
                errorMessage = e.message ?: "We couldn't add this to your Vault. Please try again."
            } finally {
                isAdding = false
            }
        }
    }

    fun orderNow() {
        if (ensureSize()) showCheckout = true
    }

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        Column(
            Modifier
                .fillMaxSize()
                .rvHazeSource(haze)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                // Hero: same 4:5 frame and key as the card, so it morphs straight in.
                Box(
                    Modifier
                        .statusBarsPadding()
                        .padding(horizontal = RvSpace.s)
                        .padding(top = RvSpace.xs)
                        .fillMaxWidth()
                        .aspectRatio(0.8f)
                        .clip(RvRadius.shapeM)
                        .background(Rv.Surface)
                        .border(1.dp, Rv.Hairline, RvRadius.shapeM),
                ) {
                    RvImage(
                        product.imageName,
                        Modifier.fillMaxSize().rvSharedElement("product-image-${product.id}", RvRadius.shapeM),
                        contentDescription = product.name,
                    )
                    if (product.isPartnerKey) {
                        PartnerKeyTag(modifier = Modifier.align(Alignment.BottomStart).padding(RvSpace.m))
                    }
                }

                Column(
                    Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.xl),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
                ) {
                    TitleBlock(product)

                    if (sizes.isNotEmpty()) {
                        Column(
                            Modifier.bringIntoViewRequester(sizeRequester),
                            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SectionHeader("Size", Modifier.weight(1f))
                                Text(
                                    selectedSize?.let { "SELECTED · $it" } ?: "PICK ONE",
                                    style = RvType.monoS,
                                    color = if (selectedSize == null) Rv.TextDim else Rv.Text,
                                )
                            }
                            Row(
                                Modifier
                                    .graphicsLayer { translationX = shake.value * density.density }
                                    .semantics { selectableGroup() },
                                horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                            ) {
                                sizes.forEach { size ->
                                    SelectChip(
                                        size,
                                        selected = selectedSize == size,
                                        modifier = Modifier.heightIn(min = RvSpace.touch).widthIn(min = 56.dp),
                                    ) {
                                        selectedSize = size
                                        sizeMissing = false
                                    }
                                }
                            }
                            AnimatedVisibility(
                                visible = sizeMissing && selectedSize == null,
                                enter = fadeIn(RvMotion.tween(RvMotion.FAST)) + expandVertically(RvMotion.tween()),
                                exit = fadeOut(RvMotion.tween(RvMotion.FAST)) + shrinkVertically(RvMotion.tween()),
                            ) {
                                Text(
                                    "Pick a size to add this to your Vault or order it.",
                                    style = RvType.bodyS,
                                    color = Rv.RedText,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                                )
                            }
                        }
                    }

                    if (specs.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                            SectionHeader("Build")
                            specs.chunked(2).forEachIndexed { row, pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                                    pair.forEachIndexed { col, spec ->
                                        SpecTile(row * 2 + col + 1, spec, Modifier.weight(1f))
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                if (related.isNotEmpty()) {
                    Column(Modifier.padding(top = RvSpace.xl), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        SectionHeader("Runs with it", Modifier.padding(horizontal = RvSpace.gutter))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = RvSpace.gutter),
                            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                        ) {
                            items(related, key = { it.id }) { item ->
                                RelatedCard(item) { nav.push(Route.ProductDetail(item, related.filter { it.id != item.id } + product)) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(with(density) { barHeight.toDp() } + RvSpace.xl))
            }
        }

        RvTopBar(onBack = { nav.pop() }, overImage = true) {
            val saved = wishlist.contains(product)
            CircleIconButton(
                if (saved) "heart.fill" else "heart",
                tint = if (saved) Rv.Red else Rv.Text,
                background = Color.Black.copy(alpha = 0.45f),
                contentDescription = if (saved) "Remove ${product.name} from wishlist" else "Add ${product.name} to wishlist",
            ) {
                haptics.tick()
                wishlist.toggle(product)
            }
        }

        RvFrostedBar(haze, Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = it.height }) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Eyebrow(
                        when {
                            sizes.isEmpty() -> "One size"
                            selectedSize != null -> "Size $selectedSize"
                            else -> "Select a size"
                        },
                        color = if (sizeMissing && selectedSize == null) Rv.RedText else Rv.TextMuted,
                        modifier = Modifier.weight(1f),
                    )
                    Price(product.price, compareAt = product.compareAtPrice)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    RvButton(
                        "ADD TO VAULT",
                        ::addToVault,
                        Modifier.weight(1f),
                        variant = RvButtonVariant.Secondary,
                        enabled = !vault.isBusy,
                        loading = isAdding,
                        height = 52.dp,
                    )
                    RvButton("ORDER NOW", ::orderNow, Modifier.weight(1f), enabled = ctaEnabled, height = 52.dp)
                }
            }
        }

        TopToast(toastVisible, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = RvSpace.s)) {
            RvToast(
                "Added to Vault",
                actionTitle = "VIEW",
                onAction = {
                    toastVisible = false
                    appNav.showVault(VaultTab.Holding)
                },
            )
        }
    }

    RvAlert("Couldn't update Vault", errorMessage) { errorMessage = null }
    FullScreenCover(showCheckout, onDismiss = { showCheckout = false }) {
        CheckoutFlowView(
            product = product,
            size = selectedSize,
            quantity = 1,
            onClose = { showCheckout = false },
            onOrderCompleted = {
                nav.pop()
                appNav.showVault(VaultTab.Orders)
            },
        )
    }
}

@Composable
private fun TitleBlock(product: Product) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
            Eyebrow("// " + product.category, color = Rv.RedText)
            product.compareAtPrice?.takeIf { it > product.price }?.let {
                Chip("${(100 - product.price * 100 / it)}% off", background = Rv.RedTint)
            }
        }
        Text(
            product.name.uppercase(),
            style = RvType.displayL,
            color = Rv.Text,
            modifier = Modifier.semantics { heading() },
        )
        Price(product.price, compareAt = product.compareAtPrice, style = RvType.price.copy(fontSize = RvType.titleL.fontSize), color = Rv.Text)
        product.description?.let { Text(it, style = RvType.body, color = Rv.TextMuted) }
    }
}

@Composable
private fun SpecTile(index: Int, spec: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .heightIn(min = 72.dp)
            .clip(RvRadius.shapeS)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, RvRadius.shapeS)
            .semantics(mergeDescendants = true) {}
            .padding(RvSpace.m),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Text(index.toString().padStart(2, '0'), style = RvType.monoS, color = Rv.RedText)
        Text(spec, style = RvType.bodyS, color = Rv.Text)
    }
}

/** Small rail card. No shared-element key: the page underneath may show the same product. */
@Composable
private fun RelatedCard(product: Product, onClick: () -> Unit) {
    Column(
        Modifier.width(140.dp).pressable(onClickLabel = "Open ${product.name}", onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        RvImage(
            product.imageName,
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.8f)
                .clip(RvRadius.shapeM)
                .background(Rv.Surface)
                .border(1.dp, Rv.Hairline, RvRadius.shapeM),
            contentDescription = null,
        )
        Text(product.name, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Price(product.price, compareAt = product.compareAtPrice)
    }
}

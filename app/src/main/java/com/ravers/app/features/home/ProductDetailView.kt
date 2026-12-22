package com.ravers.app.features.home

import com.ravers.app.features.checkout.plainError
import com.ravers.app.core.util.Fmt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.DisabledReason
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.ImagePill
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvProductCard
import com.ravers.app.core.components.RvToast
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TopToast
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.rememberRvHaze
import com.ravers.app.core.components.rvHazeSource
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.checkout.CheckoutFlowView
import com.ravers.app.features.vault.VaultTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Width of a "Runs with it" card. */
private val RelatedCardWidth = 168.dp

/** How long the "Added to Vault" toast stays up. */
private const val TOAST_MILLIS = 3500L

/**
 * Product page (2b). The image morphs from the tapped card (radius 24, the card's frame); then the
 * name in Display M as stored, the price once, size chips (bone when picked), the build as list rows
 * and "Runs with it", 32 between sections. The bottom bar holds the actions only, as pills: "Add
 * to cart" (bone Secondary), then "Buy now", the screen's one red action (Primary), at the end.
 * Products with sizes need one picked first; until then a tap on either scrolls to the sizes and shakes them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProductDetailView(product: Product, related: List<Product> = emptyList(), imageKey: String = "product-image-${product.id}") {
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
    val session = LocalSession.current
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
        // Before the size: the page starts over after a sign-in.
        if (isAdding || session.needsSignIn() || !ensureSize()) return
        isAdding = true
        scope.launch {
            try {
                // Optimistic: confirm right away; the Vault already shows the item while the server saves it.
                haptics.confirm()
                toastTick++
                vault.add(product, selectedSize)
            } catch (e: Exception) {
                haptics.reject()
                errorMessage = plainError(e, "We couldn't add this to your cart. Please try again.")
            } finally {
                isAdding = false
            }
        }
    }

    fun orderNow() {
        if (!session.needsSignIn() && ensureSize()) showCheckout = true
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
                // Image: same 4:5 frame and key as the card, so it morphs straight in.
                Box(
                    Modifier
                        .statusBarsPadding()
                        .padding(horizontal = RvSpace.gutter)
                        .padding(top = RvSpace.xs)
                        .fillMaxWidth()
                        .aspectRatio(0.8f)
                        .clip(RvRadius.shapeCard)
                        .background(Rv.Surface),
                ) {
                    RvImage(
                        product.imageName,
                        Modifier.fillMaxSize().rvSharedElement(imageKey, RvRadius.shapeCard),
                        contentDescription = product.name,
                    )
                }

                Column(
                    Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.section),
                ) {
                    TitleBlock(product)

                    if (sizes.isNotEmpty()) {
                        Column(
                            Modifier.bringIntoViewRequester(sizeRequester),
                            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Size",
                                    style = RvType.title,
                                    color = Rv.Text,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                Text(
                                    selectedSize?.let { "Size $it" } ?: if (sizeMissing) "Pick a size" else "Pick one",
                                    style = RvType.label,
                                    color = if (sizeMissing) Rv.RedText else if (selectedSize == null) Rv.TextDim else Rv.TextMuted,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                            Row(
                                Modifier
                                    .graphicsLayer { translationX = shake.value * density.density }
                                    .semantics { selectableGroup() },
                                horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap),
                            ) {
                                sizes.forEach { size ->
                                    SelectChip(
                                        size,
                                        selected = selectedSize == size,
                                        modifier = Modifier.widthIn(min = 56.dp),
                                        role = Role.RadioButton,
                                    ) {
                                        selectedSize = size
                                        sizeMissing = false
                                    }
                                }
                            }
                        }
                    }

                    if (specs.isNotEmpty()) {
                        Column {
                            Text(
                                "Build",
                                style = RvType.title,
                                color = Rv.Text,
                                modifier = Modifier.padding(bottom = RvSpace.xs).semantics { heading() },
                            )
                            specs.forEachIndexed { i, spec ->
                                RvListRow(spec, showChevron = false, showDivider = i < specs.lastIndex)
                            }
                        }
                    }
                }

                if (related.isNotEmpty()) {
                    Column(Modifier.padding(top = RvSpace.section), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        // Same Title head as "Size" and "Build" above, so the page has one heading size.
                        Text(
                            "Runs with it",
                            style = RvType.title,
                            color = Rv.Text,
                            modifier = Modifier.padding(horizontal = RvSpace.gutter).semantics { heading() },
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = RvSpace.gutter),
                            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                        ) {
                            items(related, key = { it.id }) { item ->
                                // No shared-element key: the page underneath may show the same product.
                                RvProductCard(
                                    name = item.name,
                                    price = item.price,
                                    imageName = item.imageName,
                                    modifier = Modifier.width(RelatedCardWidth),
                                    compareAt = item.compareAtPrice,
                                    onClick = { nav.push(Route.ProductDetail(item, related.filter { it.id != item.id } + product)) },
                                )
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
                if (saved) "rv.save.fill" else "rv.save",
                tint = Rv.Text,
                background = Color.Black.copy(alpha = 0.6f),
                bordered = false,
                contentDescription = if (saved) "Remove ${product.name} from wishlist" else "Add ${product.name} to wishlist",
            ) {
                haptics.tick()
                wishlist.toggle(product)
            }
        }

        // Actions only: the price is shown once, in the title block.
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
                val sizeReason = if (needsSize) "Pick a size first" else null
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    // Buy now is the one red action; Add to cart is the bone pill before it.
                    RvButton(
                        "Add to cart",
                        ::addToVault,
                        Modifier.weight(1f),
                        variant = RvButtonVariant.Secondary,
                        enabled = !vault.isBusy,
                        loading = isAdding,
                        loadingTitle = "Adding…",
                        contentDescription = sizeReason?.let { "Add to cart. $it" },
                    )
                    RvButton(
                        "Buy now",
                        ::orderNow,
                        Modifier.weight(1f),
                        enabled = ctaEnabled,
                        contentDescription = sizeReason?.let { "Buy now. $it" },
                    )
                }
                sizeReason?.let { DisabledReason(it) }
            }
        }

        TopToast(toastVisible, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = RvSpace.s)) {
            RvToast(
                "Added to your cart",
                actionTitle = "View",
                onAction = {
                    toastVisible = false
                    appNav.showVault(VaultTab.Holding)
                },
            )
        }
    }

    RvAlert("Couldn't add to your cart", errorMessage) { errorMessage = null }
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

/** The discount from [was] to [price] in whole percent, rounded down so it never claims more than it is: 4000 to 3499 gives 12. */
internal fun percentOff(price: Int, was: Int): Int = (was - price) * 100 / was

/** Name in Display M as stored (no forced capitals), the price once (struck compare price and "% off" when on sale), the description. */
@Composable
private fun TitleBlock(product: Product) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Text(
            Fmt.displayName(product.name),
            style = RvType.displayM,
            color = Rv.Text,
            modifier = Modifier.semantics { heading() },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
            Price(product.price, compareAt = product.compareAtPrice, style = RvType.readoutM, color = Rv.Text)
            product.compareAtPrice?.takeIf { it > product.price }?.let { percentOff(product.price, it) }?.takeIf { it > 0 }?.let {
                Chip("$it% off")
            }
        }
        product.description?.let {
            Text(it, style = RvType.body, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xs))
        }
    }
}

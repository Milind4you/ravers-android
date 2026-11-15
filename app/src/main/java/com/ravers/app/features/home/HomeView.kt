package com.ravers.app.features.home

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ravers.app.core.components.AppVideos
import com.ravers.app.core.components.LoopVideo
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import com.ravers.app.app.AppTab
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.AppImages
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.door.DlButton
import com.ravers.app.core.components.door.DlGhostButton
import com.ravers.app.core.components.door.DlGlyph
import com.ravers.app.core.components.door.DlIconButton
import com.ravers.app.core.components.door.DlSeam
import com.ravers.app.core.components.door.DlSkeleton
import com.ravers.app.core.components.door.DlTabs
import com.ravers.app.core.components.door.DlTopScrim
import com.ravers.app.core.components.door.develop
import com.ravers.app.core.components.door.dlPress
import com.ravers.app.core.components.door.dlStagger
import com.ravers.app.core.components.door.fadeBottom
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Dl
import com.ravers.app.core.theme.DlType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wishlist.WishlistView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long after the first visit opens that newly composed items still play their entrance. */
private const val ENTRANCE_WINDOW_MS = 1600L

/** Hero: the flagship photo, full bleed, fading into black. */
private val HeroHeight = 600.dp

/** Shelf tile width ("Just dropped"); catalog tiles split the row. */
private val ShelfTileWidth = 165.dp

/**
 * The store (Doorlight, Shop / Shop-catalog / Shop-loading boards). The flagship photo is the top
 * of the screen, full bleed and fading into black, with the wordmark, the Wishlist and Vault
 * icons and the category tabs over its scrim. Its name is the screen's one display-XL element.
 * Below: the price between seams with the pearl "Shop the drop", then "Just dropped" and "The
 * catalog" as frameless photo tiles. Section titles further down sit at 20% until they scroll up
 * into view (light follows focus). Photos breathe as skeletons until they load, then develop.
 */
@Composable
fun HomeView() {
    val model = remember { HomeViewModel().apply { load() } }
    val wishlist = LocalWishlist.current
    val vault = LocalVault.current
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
    val session = LocalSession.current
    // The root already keeps tab content clear of the tab bar.
    val dockInset = 0.dp
    val scope = rememberCoroutineScope()
    var showWishlist by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf(HomeViewModel.ALL) }
    val products = model.filtered(category)
    val listState = rememberLazyListState()

    // The first-show stagger plays once per session; tab switches come back settled.
    val first = rememberFirstTime("home:hero")
    // Only items composed while the opening plays get an entrance (not ones scrolled to later).
    var entering by remember { mutableStateOf(first) }
    LaunchedEffect(Unit) {
        if (entering) {
            delay(ENTRANCE_WINDOW_MS)
            entering = false
        }
    }

    // A product opened from the wishlist can jump to the Vault; don't leave the cover over it.
    LaunchedEffect(session.selectedTab) { if (session.selectedTab != AppTab.Home) showWishlist = false }

    fun open(product: Product) = nav.push(Route.ProductDetail(product, model.catalog.filter { it.id != product.id }))

    val tabTitles = model.categories.map { it.title.displayCase() }
    val selectedTab = model.categories.indexOfFirst { it.id == category }.coerceAtLeast(0)
    // Index of the "The catalog" header in the list, for the hero tabs to jump to.
    val catalogIndex = 1 + (if (model.newDrops.isNotEmpty()) 2 else 0)

    val topBar: @Composable () -> Unit = {
        StoreTopBar(
            wishlistCount = wishlist.count,
            vaultCount = vault.count,
            onWishlist = { showWishlist = true },
            onVault = { appNav.showVault(VaultTab.Holding) },
        )
    }

    Box(Modifier.fillMaxSize().background(Dl.Black)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = dockInset + Dl.S5),
        ) {
            val hero = model.heroProduct
            if (hero != null) {
                item(key = "hero", contentType = "hero") {
                    HeroDrop(
                        hero,
                        play = entering,
                        onOpen = { open(hero) },
                        topBar = topBar,
                        tabs = {
                            CategoryTabs(tabTitles, selectedTab) { i ->
                                category = model.categories[i].id
                                // From the hero, a category is a shortcut into the catalog.
                                scope.launch { listState.animateScrollToItem(catalogIndex) }
                            }
                        },
                    )
                }
            } else {
                item(key = "top", contentType = "top") {
                    Column(Modifier.fillMaxWidth()) {
                        topBar()
                        CategoryTabs(tabTitles, selectedTab) { i -> category = model.categories[i].id }
                    }
                }
            }

            if (model.newDrops.isNotEmpty()) {
                item(key = "drops-header", contentType = "header") {
                    SectionTitle(
                        "Just dropped",
                        Modifier
                            .padding(start = Dl.Margin, end = Dl.Margin, top = Dl.S5, bottom = Dl.S4)
                            .exposeInList(listState, "drops-header"),
                    )
                }
                item(key = "drops", contentType = "shelf") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Dl.Margin),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(model.newDrops, key = { _, drop -> drop.id }, contentType = { _, _ -> "drop" }) { index, drop ->
                            CatalogTile(
                                drop,
                                Modifier.width(ShelfTileWidth).dlStagger(index, play = entering),
                                saved = wishlist.contains(drop),
                                onOpen = { open(drop) },
                                onToggleWishlist = { wishlist.toggle(drop) },
                            )
                        }
                    }
                }
            }

            item(key = "catalog-header", contentType = "header") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = Dl.Margin, end = Dl.Margin, top = Dl.S6)
                        .exposeInList(listState, "catalog-header"),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    SectionTitle("The catalog", Modifier.weight(1f))
                    val count = "${products.size} ${if (products.size == 1) "piece" else "pieces"}"
                    Text(
                        count,
                        style = DlType.label,
                        color = Dl.Ash,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .clearAndSetSemantics {
                                liveRegion = LiveRegionMode.Polite
                                contentDescription = count
                            },
                    )
                }
            }
            item(key = "chips", contentType = "chips") {
                CategoryTabs(tabTitles, selectedTab, Modifier.padding(top = Dl.S1, bottom = Dl.S3)) { i -> category = model.categories[i].id }
            }
            if (products.isEmpty()) {
                item(key = "empty-catalog") { EmptyRack(Modifier.padding(horizontal = Dl.Margin, vertical = Dl.S5)) { category = HomeViewModel.ALL } }
            } else {
                itemsIndexed(products.chunked(2), key = { _, pair -> "catalog-${pair.first().id}" }) { index, pair ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dl.Margin)
                            .padding(bottom = 14.dp)
                            .dlStagger(index, play = entering),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        pair.forEach { product ->
                            CatalogTile(
                                product,
                                Modifier.weight(1f),
                                saved = wishlist.contains(product),
                                onOpen = { open(product) },
                                onToggleWishlist = { wishlist.toggle(product) },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        // Once the hero scrolls away, nothing may run under the status bar.
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .graphicsLayer { alpha = if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) 1f else 0f }
                .background(Dl.Black),
        )
    }

    FullScreenCover(showWishlist, onDismiss = { showWishlist = false }) {
        WishlistView(onDismiss = { showWishlist = false })
    }
}

/**
 * Light follows focus, scrubbed 1:1 with the scroll: an item low in the viewport (what is next)
 * sits at [Dl.DIM] and comes up to full exposure as it rises. Read in the draw phase only.
 */
private fun Modifier.exposeInList(state: LazyListState, key: Any): Modifier = graphicsLayer {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key }
    alpha = if (item == null) 1f else {
        val end = info.viewportEndOffset.toFloat().coerceAtLeast(1f)
        val dim = end * 0.78f
        val full = end * 0.6f
        val y = item.offset.toFloat()
        val t = ((dim - y) / (dim - full)).coerceIn(0f, 1f)
        Dl.DIM + (1f - Dl.DIM) * t
    }
}

/** A section title in display M (the scrolling store's second voice, dimmed until in focus). */
@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = DlType.m,
        color = Dl.Bone,
        maxLines = 1,
        modifier = modifier.semantics { heading() },
    )
}

/** Category filter as text tabs, scrolling sideways from the margin. */
@Composable
private fun CategoryTabs(titles: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Dl.Margin),
    ) {
        DlTabs(titles, selected, onSelect)
    }
}

/**
 * The top bar: the "ravers.in" wordmark (".in" light in bone-2) and two icons, Wishlist and the
 * Vault bag, each with its UV count badge.
 */
@Composable
private fun StoreTopBar(wishlistCount: Int, vaultCount: Int, onWishlist: () -> Unit, onVault: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(Dl.TopBar)
            .padding(start = Dl.Margin, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            buildAnnotatedString {
                append("ravers")
                withStyle(SpanStyle(fontWeight = FontWeight.Light, color = Dl.Bone2)) { append(".in") }
            },
            style = DlType.title.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.03).em),
            color = Dl.Bone,
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics {
                    heading()
                    contentDescription = "RAVERS.IN"
                },
        )
        DlIconButton(
            symbol = if (wishlistCount > 0) "heart.fill" else "heart",
            contentDescription = "Wishlist",
            onClick = onWishlist,
            badge = wishlistCount,
        )
        DlIconButton(symbol = "bag", contentDescription = "Vault", onClick = onVault, badge = vaultCount)
    }
}

/**
 * The flagship drop: a 600dp full-bleed photo fading into black (it morphs into the product page),
 * the top bar and tabs over its scrim, the live line in UV and the name in display XL. Under the
 * photo, the price between seams and the pearl "Shop the drop".
 */
@Composable
private fun HeroDrop(
    product: Product,
    play: Boolean,
    onOpen: () -> Unit,
    topBar: @Composable () -> Unit,
    tabs: @Composable () -> Unit,
) {
    val name = product.name.displayCase()
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(HeroHeight)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .fadeBottom()
                    .dlPress(onClickLabel = "Open $name", pressedFill = Color.Transparent, onClick = onOpen),
            ) {
                val video = AppVideos.resource(product.imageName)
                if (video != null) {
                    // Landscape clip on a black stage: a square under the top bar keeps it sharp and
                    // lets its dark edges melt into the page instead of upscaling it to the full hero.
                    LoopVideo(
                        video,
                        poster = product.imageName,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 64.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .rvSharedElement("product-image-${product.id}"),
                        contentDescription = "$name, the flagship drop",
                    )
                } else {
                    DlPhoto(
                        product.imageName,
                        Modifier.fillMaxSize().rvSharedElement("product-image-${product.id}"),
                        contentDescription = "$name, the flagship drop",
                        alignment = Alignment.TopCenter,
                    )
                }
            }
            DlTopScrim()

            Box(Modifier.align(Alignment.TopStart).fillMaxWidth()) { topBar() }

            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = Dl.Margin, end = Dl.Margin, bottom = 36.dp),
            ) {
                Text(
                    name,
                    style = DlType.xl,
                    color = Dl.Bone,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .offset(x = (-2).dp)
                        .semantics { heading() }
                        .dlStagger(1, play),
                )
                product.description?.let {
                    Text(
                        it,
                        style = DlType.body,
                        color = Dl.Bone2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 12.dp).dlStagger(2, play),
                    )
                }
            }
        }

        // Categories sit under the photo, where the price row used to be. The photo itself opens the drop.
        Column(Modifier.fillMaxWidth().dlStagger(2, play)) {
            DlSeam(Modifier.padding(horizontal = Dl.Margin))
            Box(Modifier.padding(vertical = Dl.S2)) { tabs() }
            DlSeam(Modifier.padding(horizontal = Dl.Margin))
        }
    }
}

/**
 * A frameless catalogue tile: the photo (no radius, no card), the name, the price (struck compare
 * price in ash), "Partner" when it is a Partner Key piece, and a 48dp heart.
 */
@Composable
private fun CatalogTile(
    product: Product,
    modifier: Modifier = Modifier,
    saved: Boolean,
    onOpen: () -> Unit,
    onToggleWishlist: () -> Unit,
) {
    val name = product.name.displayCase()
    Column(modifier) {
        Column(Modifier.fillMaxWidth().dlPress(onClickLabel = "Open $name", onClick = onOpen)) {
            DlPhoto(product.imageName, Modifier.fillMaxWidth().aspectRatio(165f / 170f), contentDescription = name)
            Text(
                name,
                style = DlType.strong,
                color = Dl.Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 2.dp)) {
                TilePrice(product.price, product.compareAtPrice)
                if (product.isPartnerKey) Text("Partner", style = DlType.label, color = Dl.Ash)
            }
            DlIconButton(
                symbol = if (saved) "heart.fill" else "heart",
                contentDescription = if (saved) "Remove ${product.name} from wishlist" else "Save ${product.name}",
                onClick = onToggleWishlist,
                modifier = Modifier.offset(x = 13.dp, y = (-6).dp),
            )
        }
    }
}

/** "₹3,499  ₹4,000" in label size: price in bone-2, the struck compare price in ash. */
@Composable
private fun TilePrice(amount: Int, compareAt: Int?) {
    val was = compareAt?.takeIf { it > amount }
    Text(
        buildAnnotatedString {
            append(Fmt.rupees(amount))
            if (was != null) {
                append("  ")
                withStyle(SpanStyle(color = Dl.Ash, textDecoration = TextDecoration.LineThrough)) { append(Fmt.rupees(was)) }
            }
        },
        style = DlType.label,
        color = Dl.Bone2,
        maxLines = 1,
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = Fmt.rupees(amount) + (was?.let { ", was ${Fmt.rupees(it)}" } ?: "")
        },
    )
}

/** Empty filter: an ash glyph, one sentence, and "Show all". No card. */
@Composable
private fun EmptyRack(modifier: Modifier = Modifier, onShowAll: () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        DlGlyph("tshirt", tint = Dl.Ash, size = 28.dp)
        Text(
            "Nothing in this category yet",
            style = DlType.title,
            color = Dl.Bone,
            modifier = Modifier.padding(top = 14.dp).semantics { heading() },
        )
        Text("New pieces land with every drop.", style = DlType.body, color = Dl.Bone2, modifier = Modifier.padding(top = 6.dp))
        DlGhostButton("Show all", onShowAll, Modifier.fillMaxWidth().padding(top = Dl.S5))
    }
}

/**
 * A rupee price in display S with the struck compare price under it in ash. Screen readers hear
 * "₹3,499, was ₹4,000". Used by the hero and the product page.
 */
@Composable
internal fun PriceStack(
    amount: Int,
    modifier: Modifier = Modifier,
    compareAt: Int? = null,
    style: TextStyle = DlType.s,
    color: Color = Dl.Bone,
) {
    val target = Fmt.rupees(amount)
    val was = compareAt?.takeIf { it > amount }
    Column(
        modifier.clearAndSetSemantics {
            contentDescription = target + (was?.let { ", was ${Fmt.rupees(it)}" } ?: "")
        },
    ) {
        Text(target, style = style, color = color, maxLines = 1)
        was?.let {
            Text(
                Fmt.rupees(it),
                style = DlType.label.copy(textDecoration = TextDecoration.LineThrough),
                color = Dl.Ash,
                maxLines = 1,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * A product photo: no frame, no radius. While it loads it breathes as a skeleton in its own shape;
 * when it arrives it develops (420 ms). A failed load leaves the underexposed lift block (no red
 * wash). Bundled asset names and remote URLs resolve as in RvImage.
 */
@Composable
internal fun DlPhoto(
    name: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    alignment: Alignment = Alignment.Center,
) {
    val model: Any? = name?.let { AppImages.resource(it) ?: it.takeIf { n -> AppImages.isRemote(n) } }
    if (model == null) {
        Box(modifier.background(Dl.Lift).semantics { if (contentDescription != null) this.contentDescription = contentDescription })
        return
    }
    SubcomposeAsyncImage(
        model = model,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = ContentScale.Crop,
        alignment = alignment,
    ) {
        when (painter.state) {
            is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent(Modifier.develop(model))
            is AsyncImagePainter.State.Error -> Box(Modifier.fillMaxSize().background(Dl.Lift))
            else -> DlSkeleton(Modifier.fillMaxSize())
        }
    }
}

/** "RAVERS TEE" → "Ravers tee"; mixed-case names are left alone. */
private fun String.displayCase(): String {
    val letters = filter { it.isLetter() }
    // Model codes such as "SIN-1" keep their capitals.
    if (letters.isEmpty() || letters.any { it.isLowerCase() } || any { it.isDigit() }) return this
    return lowercase().replaceFirstChar { it.titlecase() }
}

/** Keys that have already played their first-show motion this process. */
private val playedOnce = mutableSetOf<String>()

/** True only the first time [key] is shown in this app session (entrance motion plays once). */
@Composable
private fun rememberFirstTime(key: String): Boolean = remember(key) { playedOnce.add(key) }

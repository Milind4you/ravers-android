package com.ravers.app.features.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.PartnerKeyTag
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.features.HomeViewModel
import com.ravers.app.features.wishlist.WishlistView

@Composable
fun HomeView() {
    val model = remember { HomeViewModel() }
    val wishlist = LocalWishlist.current
    val nav = LocalNavigator.current
    var showWishlist by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { model.load() }

    Box(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 420.dp)) {
            // Header: logo + wishlist heart + bag.
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                RvImage("logo", Modifier.size(100.dp), contentScale = ContentScale.Fit)
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.plainClick { showWishlist = true }) {
                        Icon(
                            RvIcons.of(if (wishlist.count > 0) "heart.fill" else "heart"), "Wishlist",
                            tint = if (wishlist.count > 0) Rv.Red else Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                        if (wishlist.count > 0) {
                            Text(
                                "${wishlist.count}",
                                style = RvFont.system(10, FontWeight.ExtraBold),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 8.dp, y = (-6).dp)
                                    .sizeIn(minWidth = 16.dp, minHeight = 16.dp)
                                    .border(1.5.dp, Rv.Background, CircleShape)
                                    .clip(CircleShape)
                                    .background(Rv.Red),
                            )
                        }
                    }
                    Icon(RvIcons.of("bag"), null, tint = Color.White, modifier = Modifier.size(26.dp))
                }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                model.heroProduct?.let { hero ->
                    HeroProductCard(hero, Modifier.plainClick { nav.push(Route.ProductDetail(hero, model.catalog.filter { it.id != hero.id })) })
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    model.categories.forEach { category ->
                        CategoryButton(category.title, category.icon, model.selectedCategory == category.id) {
                            model.selectedCategory = category.id
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("CATEGORY", style = RvFont.system(15, FontWeight.ExtraBold).copy(letterSpacing = 1.4.sp), color = Color.White)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (model.selectedCategory == "ALL") "ALL ITEMS" else model.selectedCategory,
                        style = RvFont.system(11, FontWeight.SemiBold).copy(letterSpacing = 1.2.sp),
                        color = Rv.Text.copy(alpha = 0.75f),
                    )
                }
                // Two-column grid (LazyVGrid inside a ScrollView).
                Column(Modifier.padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    model.filteredCatalog.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { product ->
                                CatalogCard(
                                    product,
                                    Modifier.weight(1f).plainClick {
                                        nav.push(Route.ProductDetail(product, model.catalog.filter { it.id != product.id }))
                                    },
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    FullScreenCover(showWishlist, onDismiss = { showWishlist = false }) {
        WishlistView(onDismiss = { showWishlist = false })
    }
}

@Composable
private fun CategoryButton(title: String, icon: String, isSelected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (isSelected) Rv.Red else Color.Black)
            .border(1.5.dp, if (isSelected) Rv.Red else Color.White.copy(alpha = 0.5f), shape)
            .plainClick(onClick = onClick)
            .padding(12.dp)
            .size(40.dp)
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        Icon(RvIcons.of(icon), null, tint = Color.White, modifier = Modifier.size(26.dp))
    }
}

/** Slowly shifting black/crimson wash (AnimatedGradientBackground.swift). */
@Composable
fun AnimatedGradientBackground(modifier: Modifier = Modifier) {
    val t by rememberInfiniteTransition(label = "bg").animateFloat(
        0f, 1f, infiniteRepeatable(tween(5000, easing = LinearEasing), RepeatMode.Reverse), label = "t",
    )
    Box(
        modifier.background(
            Brush.linearGradient(
                listOf(Color.Black, Color(0.18f, 0f, 0.02f), Color(0.45f, 0.01f, 0.04f), Color.Black, Color(0.20f, 0f, 0.02f)),
                start = Offset(2000f * (1 - t), 2000f * (1 - t)),
                end = Offset(2000f * t, 2000f * t),
            ),
        ),
    )
}

@Composable
fun HeroProductCard(product: Product, modifier: Modifier = Modifier) {
    val imageShape = RoundedCornerShape(28.dp)
    Box(modifier.fillMaxWidth().height(480.dp)) {
        AnimatedGradientBackground(Modifier.matchParentSize())
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.padding(top = 20.dp).size(300.dp)) {
                Box(Modifier.matchParentSize().blur(25.dp).background(Rv.Red.copy(alpha = 0.12f), imageShape))
                RvImage(
                    product.imageName,
                    Modifier
                        .matchParentSize()
                        .shadow(18.dp, imageShape, ambientColor = Rv.Red.copy(alpha = 0.2f), spotColor = Rv.Red.copy(alpha = 0.2f))
                        .clip(imageShape)
                        .border(
                            1.5.dp,
                            Brush.linearGradient(listOf(Color.White.copy(alpha = 0.35f), Rv.Red.copy(alpha = 0.65f), Color.White.copy(alpha = 0.08f))),
                            imageShape,
                        ),
                )
            }
            Text(product.name, style = RvFont.system(26, FontWeight.ExtraBold).copy(letterSpacing = 0.8.sp), color = Color.White)
            Text(
                product.description ?: "",
                style = RvFont.system(12, FontWeight.Medium),
                color = Rv.Text.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 250.dp),
            )
            Text(
                "SHOP NOW",
                style = RvFont.system(14, FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(bottom = 20.dp)
                    .widthIn(max = 180.dp)
                    .clip(CircleShape)
                    .background(Rv.Red)
                    .padding(horizontal = 26.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun CatalogCard(product: Product, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Rv.Surface, Color.Black)))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
        ) {
            RvImage(product.imageName, Modifier.matchParentSize().padding(16.dp), contentScale = ContentScale.Fit)
            if (product.isPartnerKey) PartnerKeyTag(modifier = Modifier.padding(8.dp))
        }
        Text(product.name, style = RvFont.system(13, FontWeight.Bold), color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("₹${product.price}", style = RvFont.system(12, FontWeight.SemiBold), color = Color.White)
    }
}

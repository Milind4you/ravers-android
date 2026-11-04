package com.ravers.app.features.wishlist

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.NavigationStack
import com.ravers.app.app.Route
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.LocalSharedTransitionScope
import com.ravers.app.core.components.ProductCard
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * Saved pieces, presented full-screen with their own navigation stack. The stack gets
 * its own shared-transition layout, because the cover is a separate window and can't
 * morph into the tab host's overlay.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun WishlistView(onDismiss: () -> Unit) {
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
            NavigationStack {
                WishlistContent(onDismiss)
            }
        }
    }
}

@Composable
private fun WishlistContent(onDismiss: () -> Unit) {
    val wishlist = LocalWishlist.current
    val nav = LocalNavigator.current
    val haptics = rememberHaptics()
    val products = wishlist.products

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onDismiss, title = "Wishlist") {
            Text(
                "${products.size.toString().padStart(2, '0')} SAVED",
                style = RvType.monoS,
                color = Rv.Red,
                modifier = Modifier.semantics { contentDescription = "${products.size} saved" },
            )
        }
        if (products.isEmpty()) {
            RvEmptyState(
                "heart",
                "Nothing saved yet",
                "Tap the heart on any piece to keep it here for later.",
                Modifier.padding(top = RvSpace.xxxl),
                actionTitle = "BROWSE THE STORE",
                onAction = onDismiss,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 156.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxl),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                item(key = "eyebrow", span = { GridItemSpan(maxLineSpan) }) {
                    Eyebrow("// Kept for later · newest first", color = Rv.TextDim)
                }
                items(products, key = { it.id }) { product ->
                    ProductCard(
                        product,
                        Modifier.animateItem(),
                        onClick = { nav.push(Route.ProductDetail(product, products.filter { it.id != product.id })) },
                        isWishlisted = true,
                        onToggleWishlist = {
                            haptics.tick()
                            wishlist.remove(product)
                        },
                    )
                }
            }
        }
    }
}

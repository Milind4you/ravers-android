package com.ravers.app.features.wishlist

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.NavigationStack
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont

@Composable
fun WishlistView(onDismiss: () -> Unit) {
    // Presented full-screen with its own navigation stack, like the iOS cover.
    NavigationStack {
        WishlistContent(onDismiss)
    }
}

@Composable
private fun WishlistContent(onDismiss: () -> Unit) {
    val wishlist = LocalWishlist.current
    val nav = LocalNavigator.current
    Box(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton("chevron.left", tint = Rv.Text, background = Rv.Surface, onClick = onDismiss)
                Spacer(Modifier.weight(1f))
                Text("WISHLIST", style = RvFont.system(16, FontWeight.ExtraBold).copy(letterSpacing = 1.sp), color = Rv.Text)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Text("${wishlist.count}", style = RvFont.system(13, FontWeight.ExtraBold, mono = true), color = Rv.Red)
                }
            }
            if (wishlist.products.isEmpty()) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                ) {
                    Icon(RvIcons.of("heart"), null, tint = Rv.TextMuted, modifier = Modifier.size(48.dp))
                    Text("Nothing saved yet", style = RvFont.system(18, FontWeight.ExtraBold), color = Rv.Text)
                    Text(
                        "Tap the heart on any drop to keep it here for later.",
                        style = RvFont.system(13, FontWeight.Medium),
                        color = Rv.TextMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 40.dp),
                    )
                }
            } else {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    wishlist.products.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { product ->
                                WishlistCard(
                                    product,
                                    Modifier.weight(1f).plainClick {
                                        nav.push(Route.ProductDetail(product, wishlist.products.filter { it.id != product.id }))
                                    },
                                ) { wishlist.remove(product) }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WishlistCard(product: Product, modifier: Modifier, onRemove: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Rv.Surface, Color.Black)))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
        ) {
            RvImage(product.imageName, Modifier.matchParentSize().padding(16.dp), contentScale = ContentScale.Fit)
            CircleIconButton(
                "heart.fill", Modifier.align(Alignment.TopEnd).padding(8.dp), size = 34.dp, iconSize = 16.dp,
                tint = Rv.Red, background = Color.White.copy(alpha = 0.12f), onClick = onRemove,
            )
        }
        Text(product.name, style = RvFont.system(13, FontWeight.Bold), color = Rv.Text, maxLines = 1)
        Text("₹${product.price}", style = RvFont.system(12, FontWeight.SemiBold), color = Color.White)
    }
}

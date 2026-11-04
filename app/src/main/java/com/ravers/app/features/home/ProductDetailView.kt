package com.ravers.app.features.home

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalVault
import com.ravers.app.app.LocalWishlist
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.PartnerKeyTag
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.TopToast
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.CheckoutFlowView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ProductDetailView(product: Product, related: List<Product> = emptyList()) {
    val nav = LocalNavigator.current
    val vault = LocalVault.current
    val wishlist = LocalWishlist.current
    val scope = rememberCoroutineScope()
    var selectedSize by rememberSaveable { mutableStateOf<String?>(null) }
    var showVaultToast by rememberSaveable { mutableStateOf(false) }
    var showCheckout by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val sizes = product.sizes ?: emptyList()
    val specs = product.specs ?: emptyList()

    fun addToVault() = scope.launch {
        try {
            vault.add(product, selectedSize)
        } catch (e: Exception) {
            errorMessage = e.message
            return@launch
        }
        showVaultToast = true
        delay(900)
        showVaultToast = false
        nav.push(Route.Vault)
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                // Hero image with a bottom fade into the background.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(550.dp)
                        .background(Brush.verticalGradient(listOf(Color(0.10f, 0.02f, 0.03f), Color.Black))),
                ) {
                    RvImage(product.imageName, Modifier.matchParentSize())
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(120.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Rv.Background))),
                    )
                }
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    TagRow(product)
                    TitleBlock(product)
                    if (sizes.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionLabel("SIZE")
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                sizes.forEach { size ->
                                    val selected = selectedSize == size
                                    val shape = RoundedCornerShape(12.dp)
                                    Box(
                                        Modifier
                                            .size(width = 48.dp, height = 44.dp)
                                            .clip(shape)
                                            .background(if (selected) Rv.Red else Color.White.copy(alpha = 0.04f))
                                            .border(1.5.dp, if (selected) Rv.Red else Color.White.copy(alpha = 0.22f), shape)
                                            .plainClick { selectedSize = size },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(size, style = RvFont.system(14, FontWeight.Bold), color = if (selected) Color.Black else Color.White)
                                    }
                                }
                            }
                        }
                    }
                    if (specs.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            specs.chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { spec ->
                                        val shape = RoundedCornerShape(12.dp)
                                        Text(
                                            spec,
                                            style = RvFont.system(11, FontWeight.Medium),
                                            color = Rv.Text.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(shape)
                                                .background(Color.White.copy(alpha = 0.04f))
                                                .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                        )
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    if (related.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            SectionLabel("RUNS WITH IT")
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                related.forEach { item ->
                                    RelatedProductCard(item, Modifier.plainClick {
                                        nav.push(Route.ProductDetail(item, related.filter { it.id != item.id }))
                                    })
                                }
                            }
                        }
                    }
                }
            }
            // Floating header.
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 18.dp).padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton("chevron.left") { nav.pop() }
                Spacer(Modifier.weight(1f))
                val saved = wishlist.contains(product)
                CircleIconButton(if (saved) "heart.fill" else "heart", tint = if (saved) Rv.Red else Color.White) {
                    wishlist.toggle(product)
                }
            }
            TopToast(showVaultToast, Modifier.statusBarsPadding().padding(horizontal = 16.dp)) {
                VaultToast(product)
            }
        }
        // Bottom bar (safeAreaInset).
        Column(Modifier.background(Color(0xFF111114).copy(alpha = 0.96f)).navigationBarsPadding()) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Row(
                Modifier.padding(horizontal = 18.dp).padding(top = 12.dp, bottom = 8.dp).alpha(if (vault.isBusy) 0.5f else 1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BarButton("ADD TO VAULT", Modifier.weight(1f), enabled = !vault.isBusy) { addToVault() }
                BarButton("ORDER NOW", Modifier.weight(1f), enabled = !vault.isBusy) { showCheckout = true }
            }
        }
    }

    RvAlert("Couldn't update Vault", errorMessage) { errorMessage = null }
    FullScreenCover(showCheckout, onDismiss = { showCheckout = false }) {
        CheckoutFlowView(
            product = product, size = selectedSize, quantity = 1,
            onClose = { showCheckout = false }, onOrderCompleted = {},
        )
    }
}

@Composable
private fun BarButton(title: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).background(Rv.Red).plainClick(enabled, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = RvFont.system(14, FontWeight.Bold).copy(letterSpacing = 0.6.sp), color = Color.White)
    }
}

@Composable
private fun VaultToast(product: Product) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(18.dp, shape, ambientColor = Rv.Red.copy(alpha = 0.45f), spotColor = Rv.Red.copy(alpha = 0.45f))
            .clip(shape)
            .background(RvGradient.redCTA)
            .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(RvIcons.of("checkmark.circle.fill"), null, tint = Color.White, modifier = Modifier.size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("ADDED TO VAULT", style = RvFont.system(13, FontWeight.ExtraBold).copy(letterSpacing = 0.8.sp), color = Color.White)
            Text(product.name, style = RvFont.system(11, FontWeight.Medium), color = Color.White.copy(alpha = 0.9f), maxLines = 1)
        }
    }
}

@Composable
private fun TagRow(product: Product) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            product.category,
            style = RvFont.system(10, FontWeight.Bold, mono = true).copy(letterSpacing = 1.2.sp),
            color = Rv.TextMuted,
            modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
        )
        if (product.isPartnerKey) {
            Row(
                Modifier.border(1.dp, Rv.Red.copy(alpha = 0.6f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Key, null, tint = Rv.Red, modifier = Modifier.size(11.dp))
                Text("PARTNER KEY", style = RvFont.system(10, FontWeight.Bold, mono = true).copy(letterSpacing = 1.2.sp), color = Rv.Red)
            }
        }
    }
}

@Composable
private fun TitleBlock(product: Product) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(product.name, style = RvFont.system(30, FontWeight.ExtraBold).copy(letterSpacing = 0.5.sp), color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            Text(Fmt.rupees(product.price), style = RvFont.system(20, FontWeight.Bold), color = Rv.Red)
            product.compareAtPrice?.let {
                Text(
                    Fmt.rupees(it),
                    style = RvFont.system(14, FontWeight.SemiBold).copy(textDecoration = TextDecoration.LineThrough),
                    color = Rv.TextMuted,
                )
            }
        }
        product.description?.let {
            Text(it, style = RvFont.system(13, FontWeight.Medium).copy(lineHeight = 19.sp), color = Rv.TextMuted)
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = RvFont.system(13, FontWeight.ExtraBold).copy(letterSpacing = 1.4.sp), color = Color.White)
}

@Composable
private fun RelatedProductCard(product: Product, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .size(width = 150.dp, height = 170.dp)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Rv.RedDeep.copy(alpha = 0.55f), Color.Black)))
                .border(1.dp, Color.White.copy(alpha = 0.12f), shape),
        ) {
            RvImage(product.imageName, Modifier.matchParentSize().padding(14.dp), contentScale = ContentScale.Fit)
            if (product.isPartnerKey) PartnerKeyTag(modifier = Modifier.padding(8.dp).scale(0.85f))
        }
        Text(product.name, style = RvFont.system(12, FontWeight.Bold), color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Fmt.rupees(product.price), style = RvFont.system(12, FontWeight.SemiBold), color = Color.White)
    }
}

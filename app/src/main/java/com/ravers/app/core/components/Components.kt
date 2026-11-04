package com.ravers.app.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.util.Fmt

/** `.buttonStyle(.plain)` style click without the Material ripple. */
fun Modifier.plainClick(enabled: Boolean = true, onClick: () -> Unit): Modifier = this.then(
    Modifier.clickable(
        enabled = enabled,
        interactionSource = MutableInteractionSource(),
        indication = null,
        onClick = onClick,
    ),
)

@Composable
fun PrimaryButton(
    title: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    height: Dp = 60.dp,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(RvGradient.redCTA)
            .alpha(if (enabled) 1f else 0.5f)
            .plainClick(enabled && !loading, onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
        }
        Text(title, style = RvFont.system(18, FontWeight.Bold), color = Color.White)
    }
}

@Composable
fun PartnerKeyTag(text: String = "PARTNER KEY", modifier: Modifier = Modifier) {
    Text(
        text,
        style = RvFont.system(10, FontWeight.Bold, mono = true).copy(letterSpacing = 1.2.sp),
        color = Rv.Red,
        modifier = modifier
            .border(1.dp, Rv.Red.copy(alpha = 0.6f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
fun SaveButton(modifier: Modifier = Modifier) {
    var isSaved by remember { mutableStateOf(false) }
    CircleIconButton(
        symbol = if (isSaved) "bookmark.fill" else "bookmark",
        modifier = modifier,
        onClick = { isSaved = !isSaved },
    )
}

/** The round translucent icon button used in headers across the app. */
@Composable
fun CircleIconButton(
    symbol: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 18.dp,
    tint: Color = Color.White,
    background: Color = Color.White.copy(alpha = 0.06f),
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .border(1.dp, Rv.Border, CircleShape)
            .plainClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(RvIcons.of(symbol), contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun ProductCard(product: Product, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Rv.Surface),
        ) {
            if (product.isPartnerKey) PartnerKeyTag(modifier = Modifier.padding(10.dp))
        }
        Text(product.name, style = RvFont.system(15, FontWeight.Bold), color = Rv.Text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("₹${product.price}", style = RvFont.system(14, FontWeight.SemiBold), color = Rv.Text)
            product.compareAtPrice?.let {
                Text(
                    "₹$it",
                    style = RvFont.system(13).copy(textDecoration = TextDecoration.LineThrough),
                    color = Rv.TextMuted,
                )
            }
        }
    }
}

/** A themed gradient used when an event image asset is missing. */
val EventFallbackBrush: Brush
    get() = Brush.linearGradient(listOf(Rv.RedDeep, Color.Black), start = Offset(Float.POSITIVE_INFINITY, 0f), end = Offset(0f, Float.POSITIVE_INFINITY))

@Composable
fun EventCard(
    event: Event,
    modifier: Modifier = Modifier,
    isSaved: Boolean = false,
    onSave: () -> Unit = {},
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(shape)
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape),
    ) {
        RvImage(event.imageName, Modifier.fillMaxSize(), fallback = { Box(it.background(EventFallbackBrush)) })
        // Legibility gradient so text sits over any image.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.5f to Color.Transparent,
                        0.75f to Color.Black.copy(alpha = 0.35f),
                        1f to Color.Black.copy(alpha = 0.9f),
                    ),
                ),
        )
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
            Text(
                Fmt.dateBadge(event.date),
                style = RvFont.system(11, FontWeight.Bold, mono = true).copy(letterSpacing = 1.sp),
                color = Rv.Text,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .padding(horizontal = 11.dp, vertical = 7.dp),
            )
            Spacer(Modifier.weight(1f))
            CircleIconButton(
                symbol = if (isSaved) "bookmark.fill" else "bookmark",
                size = 36.dp,
                iconSize = 16.dp,
                tint = if (isSaved) Rv.Red else Rv.Text,
                background = Color.Black.copy(alpha = 0.45f),
                onClick = onSave,
            )
        }
        Column(
            Modifier.align(Alignment.BottomStart).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(event.name, style = RvFont.system(26, FontWeight.Black), color = Rv.Text)
            val subtitle = event.distanceKm?.let { "${event.venue} · ${"%.1f".format(it)} km" } ?: "${event.venue}, ${event.city}"
            Text(
                subtitle,
                style = RvFont.system(12, FontWeight.Medium),
                color = Rv.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                event.genres.forEach { Chip(it) }
                Spacer(Modifier.weight(1f))
                Text("from ₹${event.fromPrice}", style = RvFont.system(14, FontWeight.Bold), color = Rv.Text)
            }
        }
    }
}

/** Small translucent capsule label. */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, background: Color = Color.White.copy(alpha = 0.10f), color: Color = Rv.Text) {
    Text(
        text,
        style = RvFont.system(11, FontWeight.SemiBold),
        color = color,
        modifier = modifier
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/** Selectable capsule used for multi-select taste chips. */
@Composable
fun SelectChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        style = RvFont.system(13, FontWeight.SemiBold),
        color = if (selected) Color.White else Rv.Text,
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) Rv.Red else Color.White.copy(alpha = 0.06f))
            .border(1.dp, if (selected) Rv.Red else Rv.Border, CircleShape)
            .plainClick(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

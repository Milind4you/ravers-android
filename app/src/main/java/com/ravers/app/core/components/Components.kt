package com.ravers.app.core.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt

// ───────────────────────── Text & structure ─────────────────────────

/**
 * Tab-root header: the display title, with optional trailing controls on the right margin.
 * Every tab uses this so the five roots read as one product.
 */
@Composable
fun TabHeader(
    title: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.m, bottom = RvSpace.l),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            eyebrow?.let { Eyebrow(it, color = Rv.RedText) }
            AutoFitText(title.uppercase(), RvType.displayL, color = Rv.Text, modifier = Modifier.semantics { heading() })
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
    }
}

/**
 * Single-line text that steps its font size down until it fits, so display
 * headlines never break mid-word ("RAVERS.I / N") on narrow phones.
 */
@Composable
fun AutoFitText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Rv.Text, minScale: Float = 0.6f) {
    var scale by remember(text) { mutableStateOf(1f) }
    var fits by remember(text) { mutableStateOf(false) }
    Text(
        text,
        style = style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale),
        color = color,
        maxLines = 1,
        softWrap = false,
        // Skip drawing the intermediate, overflowing sizes.
        modifier = modifier.drawWithContent { if (fits) drawContent() },
        onTextLayout = {
            if (it.hasVisualOverflow && scale > minScale) {
                scale = (scale - 0.08f).coerceAtLeast(minScale)
            } else {
                fits = true
            }
        },
    )
}

/** Top bar for pushed screens: back button, optional title, trailing actions. */
@Composable
fun RvTopBar(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String? = null,
    overImage: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(horizontal = RvSpace.gutter - RvSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) BackButton(onBack, overImage = overImage)
        if (title != null) {
            Text(
                title,
                style = RvType.titleM,
                color = Rv.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = RvSpace.s).semantics { heading() },
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Mono uppercase label. The "frequency readout" voice of the brand. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = Rv.TextMuted) {
    Text(text.uppercase(), style = RvType.eyebrow, color = color, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Section title with a red tick and an optional trailing action. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 32.dp).semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 3.dp, height = 12.dp).background(Rv.Red))
        Spacer(Modifier.width(RvSpace.s))
        Eyebrow(title, color = Rv.Text, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) TextAction(action.uppercase(), onAction, color = Rv.TextMuted)
    }
}

/** Hairline divider. */
@Composable
fun RvDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Rv.Hairline))
}

/** Surface card with a hairline border; tappable when [onClick] is set. */
@Composable
fun RvCard(
    modifier: Modifier = Modifier,
    shape: Shape = RvRadius.shapeM,
    color: Color = Rv.Surface,
    contentPadding: PaddingValues = PaddingValues(RvSpace.l),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(shape)
            .background(color)
            .border(1.dp, Rv.Hairline, shape)
            .then(if (onClick != null) Modifier.pressable(pressedScale = 0.985f, onClick = onClick) else Modifier)
            .padding(contentPadding),
        content = content,
    )
}

/** Rupee price in Space Mono, with an optional struck-through compare-at price. */
@Composable
fun Price(
    amount: Int,
    modifier: Modifier = Modifier,
    compareAt: Int? = null,
    style: TextStyle = RvType.price,
    color: Color = Rv.Text,
    prefix: String? = null,
) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.Bottom) {
        Text((prefix?.let { "$it " } ?: "") + Fmt.rupees(amount), style = style, color = color)
        compareAt?.takeIf { it > amount }?.let {
            Text(
                Fmt.rupees(it),
                style = RvType.mono.copy(textDecoration = TextDecoration.LineThrough),
                color = Rv.TextDim,
                modifier = Modifier.semantics { contentDescription = "was ${Fmt.rupees(it)}" },
            )
        }
    }
}

// ───────────────────────── Tags & chips ─────────────────────────

@Composable
fun PartnerKeyTag(text: String = "PARTNER KEY", modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, Rv.Red.copy(alpha = 0.6f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Rv.Red))
        Text(text, style = RvType.monoS, color = Rv.Text)
    }
}

/** Small translucent capsule label (genres, statuses). Mono uppercase. */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, background: Color = Color.White.copy(alpha = 0.10f), color: Color = Rv.Text) {
    Text(
        text.uppercase(),
        style = RvType.monoS,
        color = color,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/** Selectable capsule (filters, taste chips, sizes). Announces its selected state. */
@Composable
fun SelectChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val fill by animateColorAsState(if (selected) Rv.Red else Rv.Overlay, RvMotion.tween(RvMotion.FAST), label = "chipFill")
    val stroke by animateColorAsState(if (selected) Rv.Red else Rv.Border, RvMotion.tween(RvMotion.FAST), label = "chipStroke")
    val haptics = rememberHaptics()
    Box(
        modifier
            .heightIn(min = RvSpace.touch)
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, stroke, CircleShape)
            .semantics { this.selected = selected }
            .pressable(role = Role.Checkbox, pressedScale = 0.95f) {
                haptics.tick()
                onClick()
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.label, color = if (selected) Rv.OnRed else Rv.Text, maxLines = 1)
    }
}

/** Bookmark toggle (kept for compatibility; prefer driving it from BookmarkStore). */
@Composable
fun SaveButton(modifier: Modifier = Modifier) {
    var isSaved by remember { mutableStateOf(false) }
    CircleIconButton(
        symbol = if (isSaved) "bookmark.fill" else "bookmark",
        modifier = modifier,
        tint = if (isSaved) Rv.Red else Rv.Text,
        onClick = { isSaved = !isSaved },
    )
}

// ───────────────────────── Cards ─────────────────────────

/**
 * Product tile: 4:5 image on a lifted surface, Partner Key tag, name and mono price.
 * The image carries the "product-image-<id>" shared-element key.
 */
@Composable
fun ProductCard(
    product: Product,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    isWishlisted: Boolean? = null,
    onToggleWishlist: (() -> Unit)? = null,
) {
    Column(
        modifier
            .then(if (onClick != null) Modifier.pressable(onClickLabel = "Open ${product.name}", onClick = onClick) else Modifier),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Box(
            Modifier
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
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.7f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.35f))))
            if (product.isPartnerKey) PartnerKeyTag(modifier = Modifier.padding(RvSpace.s))
            if (isWishlisted != null && onToggleWishlist != null) {
                CircleIconButton(
                    if (isWishlisted) "heart.fill" else "heart",
                    Modifier.align(Alignment.TopEnd),
                    size = 34.dp,
                    iconSize = 16.dp,
                    tint = if (isWishlisted) Rv.Red else Rv.Text,
                    background = Color.Black.copy(alpha = 0.45f),
                    onClick = onToggleWishlist,
                )
            }
        }
        Text(product.name, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Price(product.price, compareAt = product.compareAtPrice)
    }
}

/** A themed gradient used when an event image asset is missing. */
val EventFallbackBrush: Brush
    get() = RvGradient.fallback

/**
 * Event poster card: full-bleed photo, date readout, bookmark, Syne title,
 * genre chips and a mono "FROM ₹" price. The photo carries "event-image-<id>".
 */
@Composable
fun EventCard(
    event: Event,
    modifier: Modifier = Modifier,
    isSaved: Boolean = false,
    onSave: () -> Unit = {},
    height: Dp = 300.dp,
) {
    val shape = RvRadius.shapeL
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .border(1.dp, Rv.Hairline, shape),
    ) {
        RvImage(
            event.imageName,
            Modifier.fillMaxSize().rvSharedElement("event-image-${event.id}", shape),
            fallback = { Box(it.background(EventFallbackBrush)) },
        )
        Box(Modifier.fillMaxSize().background(RvGradient.imageScrim))
        Row(Modifier.fillMaxWidth().padding(start = RvSpace.l, end = RvSpace.xs, top = RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
            DateReadout(event)
            Spacer(Modifier.weight(1f))
            CircleIconButton(
                symbol = if (isSaved) "bookmark.fill" else "bookmark",
                size = 36.dp,
                iconSize = 16.dp,
                tint = if (isSaved) Rv.Red else Rv.Text,
                background = Color.Black.copy(alpha = 0.45f),
                contentDescription = if (isSaved) "Remove ${event.name} from saved" else "Save ${event.name}",
                onClick = onSave,
            )
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { event.genres.take(3).forEach { Chip(it) } }
            Text(event.name.uppercase(), style = RvType.displayM, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val subtitle = event.distanceKm?.let { "${event.venue} · ${"%.1f".format(it)} km" } ?: "${event.venue}, ${event.city}"
                Text(subtitle, style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(RvSpace.s))
                if (event.fromPrice > 0) Price(event.fromPrice, prefix = "FROM")
            }
        }
    }
}

/** "● THU, 12 NOV · 22:00" mono readout pill. */
@Composable
fun DateReadout(event: Event, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Rv.Red))
        Text(Fmt.dateBadge(event.date), style = RvType.monoS, color = Rv.Text)
    }
}

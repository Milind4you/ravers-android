package com.ravers.app.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFonts
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt

/*
 * Cards (direction 2b, built on 2a). No coloured stripes, no stat blocks: image, title, the one fact
 * you need. Party, product and order cards share the radius 24 frame with a Hairline 12 ring.
 * All take plain values so any feature can use them; model-bound wrappers live in Components.kt
 * (EventCard, ProductCard).
 */

private val Tnum = "tnum"

/** Neutral image matte used while an image is missing: Surface 2. */
private val MatteFallback: @Composable (Modifier) -> Unit = { Box(it.background(Rv.Surface)) }

/**
 * Full-bleed poster card for the feed (radius 24, hairline ring). The photo fills the card; a dark fade
 * at the bottom carries the Display M title, the venue (pin) and "genres · DJs" (note). The date pill
 * with a calendar sits top left, the save heart top right, and the price as a red "₹899 →" button
 * bottom right (or [priceLabel], e.g. "Hosted by you"). [imageHeight] is the photo above the text area.
 */
@Composable
fun RvPartyCard(
    title: String,
    venue: String,
    dateLabel: String?,
    imageName: String?,
    modifier: Modifier = Modifier,
    details: String? = null,
    fromPrice: Int? = null,
    priceLabel: String? = null,
    isSaved: Boolean? = null,
    onToggleSave: () -> Unit = {},
    imageHeight: Dp = 196.dp,
    sharedElementKey: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RvRadius.shapeCard
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = imageHeight + 124.dp)
            .clip(shape)
            .background(Rv.Surface)
            .then(if (onClick != null) Modifier.pressable(onClickLabel = "Open $title", pressedScale = 0.985f, focusShape = shape, onClick = onClick) else Modifier),
    ) {
        RvImage(
            imageName,
            Modifier.matchParentSize().then(if (sharedElementKey != null) Modifier.rvSharedElement(sharedElementKey, shape) else Modifier),
            fallback = MatteFallback,
        )
        // Fade so the text stays readable on any poster.
        Box(
            Modifier.matchParentSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.45f to Color.Transparent,
                    0.78f to Color.Black.copy(alpha = 0.72f),
                    1f to Color.Black.copy(alpha = 0.92f),
                ),
            ),
        )
        if (dateLabel != null) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(RvSpace.m)
                    .heightIn(min = 32.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .border(1.dp, Rv.Hairline14, CircleShape)
                    .padding(horizontal = RvSpace.m, vertical = RvSpace.xxs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.CalendarMonth, null, tint = Rv.Text, modifier = Modifier.size(16.dp))
                Text(dateLabel, style = RvType.labelStrong, color = Rv.Text, maxLines = 1)
            }
        }
        if (isSaved != null) {
            CircleIconButton(
                symbol = if (isSaved) "rv.save.fill" else "rv.save",
                modifier = Modifier.align(Alignment.TopEnd).padding(RvSpace.xs),
                size = 40.dp,
                iconSize = 20.dp,
                background = Color.Black.copy(alpha = 0.45f),
                bordered = false,
                contentDescription = if (isSaved) "Remove $title from saved" else "Save $title",
                onClick = onToggleSave,
            )
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = RvSpace.l, end = RvSpace.l, bottom = RvSpace.l),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                // Hyphenate: at large font sizes one long word ("Thiruvananthapuram") would otherwise split anywhere.
                Text(title, style = RvType.displayM.copy(hyphens = Hyphens.Auto), color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                CardMetaLine(Icons.Outlined.Place, venue)
                details?.let { CardMetaLine(Icons.Outlined.MusicNote, it) }
            }
            if (fromPrice != null || priceLabel != null) {
                Box(Modifier.padding(start = RvSpace.m)) {
                    if (priceLabel != null) {
                        Text(priceLabel, style = RvType.labelStrong, color = Rv.Text, maxLines = 1)
                    } else {
                        Row(
                            Modifier
                                .heightIn(min = 44.dp)
                                .clip(CircleShape)
                                .background(Rv.Red)
                                .padding(horizontal = RvSpace.l)
                                .semantics(mergeDescendants = true) { contentDescription = "From ${Fmt.rupees(fromPrice!!)}" },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                        ) {
                            Text(Fmt.rupees(fromPrice!!), style = RvType.price, color = Color.White, maxLines = 1)
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        // Ring drawn last, so it sits on the image edge and holds bright posters in.
        Box(Modifier.matchParentSize().border(1.dp, Rv.Hairline12, shape))
    }
}

/** One small icon and a line of muted text, for the party card's venue and lineup. */
@Composable
private fun CardMetaLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
        Text(text, style = RvType.label, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Pass ticket for the Vault list: Bone fill, cut corners 12, Ink text. Left: [dateLabel] Caption
 * 600 Ink 2, [title] Display M (uppercase), [detail] Label Ink 2 ("Front Pit · admits 3"); right: a
 * 96-wide QR column ([qrContent]) behind a 1.5dp dashed Ink 25% divider. [statusLabel] (e.g.
 * "Used", "Payment pending") shows under the detail in Caption 600 Ink 2 with words, not colour.
 */
@Composable
fun RvPassTicketCard(
    dateLabel: String,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    qrContent: String? = null,
    statusLabel: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = "Show pass",
) {
    val shape = RvRadius.ticketS
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(Rv.Bone)
            .then(if (onClick != null) Modifier.pressable(onClickLabel = onClickLabel, pressedScale = 0.985f, focusShape = shape, onClick = onClick) else Modifier),
    ) {
        Column(Modifier.weight(1f).padding(RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(dateLabel, style = RvType.captionStrong, color = Rv.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title.uppercase(), style = RvType.ticketCardTitle, color = Rv.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = RvType.label, color = Rv.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            statusLabel?.let { Text(it, style = RvType.captionStrong, color = Rv.Ink2) }
        }
        if (qrContent != null) {
            Box(
                Modifier
                    .width(96.dp)
                    .fillMaxHeight()
                    .drawBehind {
                        drawLine(
                            Rv.Ink.copy(alpha = 0.25f), Offset(0f, 0f), Offset(0f, size.height), 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                        )
                    }
                    .padding(RvSpace.m),
                contentAlignment = Alignment.Center,
            ) {
                QrSquare(qrContent, contentDescription = "QR code for $title")
            }
        }
    }
}

/** One cell of the door ticket footer. */
class DoorTicketCell(val label: String, val value: String, val display: Boolean = false)

/**
 * Full-screen door pass ticket: Bone, cut corners 16. [title] Display L Ink (uppercase), [meta]
 * Label Ink 2 ("Sat 28 Nov · Doors 9 PM · Warehouse 7"); a tear line (1.5dp dashed Ink 25%) with
 * two 22dp black punch-outs; the QR full width with 22 padding; a footer of [cells] split by Ink 14%
 * hairlines (label Caption 600 Ink 2 over the value: Display L when `display`, else Body 600).
 * Place with 24 side margins; call [ScanBoost] on the screen.
 */
@Composable
fun RvDoorTicket(
    title: String,
    meta: String,
    qrContent: String,
    cells: List<DoorTicketCell>,
    modifier: Modifier = Modifier,
    qrContentDescription: String = "Entry QR code",
) {
    val punch = 22.dp
    Column(
        modifier
            .fillMaxWidth()
            .clip(RvRadius.ticketL)
            .background(Rv.Bone),
    ) {
        Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = RvSpace.l), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title.uppercase(), style = RvType.ticketTitle, color = Rv.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            Text(meta, style = RvType.label, color = Rv.Ink2)
        }
        // Tear line with punch-outs at both edges.
        Box(
            Modifier
                .fillMaxWidth()
                .height(punch)
                .drawWithContent {
                    val y = size.height / 2f
                    val r = punch.toPx() / 2f
                    drawLine(
                        Rv.Ink.copy(alpha = 0.25f), Offset(r + 6.dp.toPx(), y), Offset(size.width - r - 6.dp.toPx(), y), 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                    )
                    drawCircle(Rv.Background, r, Offset(0f, y))
                    drawCircle(Rv.Background, r, Offset(size.width, y))
                },
        )
        Box(Modifier.fillMaxWidth().padding(22.dp)) {
            QrSquare(qrContent, contentDescription = qrContentDescription)
        }
        if (cells.isNotEmpty()) {
            RvDivider(color = Rv.Ink.copy(alpha = 0.14f))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                cells.forEachIndexed { i, cell ->
                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Rv.Ink.copy(alpha = 0.14f)))
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(horizontal = RvSpace.l, vertical = RvSpace.m)
                            .semantics(mergeDescendants = true) {},
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(cell.label, style = RvType.captionStrong, color = Rv.Ink2, maxLines = 1)
                        Text(
                            if (cell.display) cell.value.uppercase() else cell.value,
                            style = if (cell.display) RvType.ticketTitle else RvType.bodyStrong,
                            color = Rv.Ink,
                            // Long tier names ("Main Floor - Phase 1") wrap instead of cutting off.
                            maxLines = if (cell.display) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Product tile (2b): 4:5 image in a radius 24 frame with a 1dp Hairline 12 ring drawn over the
 * picture (Surface 2 matte while it loads), the same frame as the party card. Under it [name]
 * Label 600 and [price] Label Muted (with a struck [compareAt]); [stockLabel] pill bottom-left
 * ("Only M left", 24 tall, black 70%); [tag] pill top-left; save toggle
 * top-right when [isSaved] is non-null.
 */
@Composable
fun RvProductCard(
    name: String,
    price: Int,
    imageName: String?,
    modifier: Modifier = Modifier,
    compareAt: Int? = null,
    stockLabel: String? = null,
    tag: String? = null,
    sharedElementKey: String? = null,
    isSaved: Boolean? = null,
    onToggleSave: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    heartModifier: Modifier = Modifier,
) {
    val shape = RvRadius.shapeCard
    Column(
        modifier.then(if (onClick != null) Modifier.pressable(onClickLabel = "Open $name", pressedScale = 0.985f, focusShape = shape, onClick = onClick) else Modifier),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.8f)
                .clip(shape)
                .background(Rv.Surface)
                // Drawn after the picture, so the ring sits on the image edge and holds bright shots in.
                .border(1.dp, Rv.Hairline12, shape),
        ) {
            RvImage(
                imageName,
                Modifier.fillMaxSize().then(if (sharedElementKey != null) Modifier.rvSharedElement(sharedElementKey, shape) else Modifier),
                contentDescription = name,
                fallback = MatteFallback,
            )
            // 8 in: a 24-tall pill's round end sits inside the 24 corner, and on a 156-wide tile
            // a long tag still clears the save circle.
            tag?.let { ImagePill(it, Modifier.align(Alignment.TopStart).padding(RvSpace.s)) }
            stockLabel?.let { ImagePill(it, Modifier.align(Alignment.BottomStart).padding(RvSpace.s)) }
            if (isSaved != null && onToggleSave != null) {
                // The 36 circle in its 48 touch box shares the corner's centre, so it sits inside the curve.
                CircleIconButton(
                    if (isSaved) "rv.save.fill" else "rv.save",
                    Modifier.align(Alignment.TopEnd).then(heartModifier),
                    size = 36.dp,
                    iconSize = 18.dp,
                    background = Color.Black.copy(alpha = 0.6f),
                    bordered = false,
                    contentDescription = if (isSaved) "Remove $name from wishlist" else "Add $name to wishlist",
                    onClick = onToggleSave,
                )
            }
        }
        Text(name, style = RvType.labelStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = RvSpace.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.rupees(price), style = RvType.label.copy(fontFeatureSettings = Tnum), color = Rv.TextMuted)
            compareAt?.takeIf { it > price }?.let {
                Text(
                    Fmt.rupees(it),
                    style = RvType.monoS.copy(textDecoration = TextDecoration.LineThrough),
                    color = Rv.TextDim,
                    modifier = Modifier.semantics { contentDescription = "was ${Fmt.rupees(it)}" },
                )
            }
        }
    }
}

/**
 * Order card (2b): outlined, since it sits on the page (Base fill, 1dp Hairline 12 ring, radius 24,
 * 20 padding); a 56×70 thumb (radius 12); [title] Body 600 ("Bassline Tech Hoodie · L"), [status]
 * Label Muted ("On the way · arrives Tue 1 Dec"), [orderId] Mono Caption Dim. Under it, when
 * [stepsDone] is set (0..steps.size), a 3-segment progress (3dp, Bone done / bone 20% to do) with
 * Caption Dim [steps] labels. At a font scale of 1.5 or more, [trailing] (the price) moves under the
 * order id so the title keeps the row's width instead of squeezing into a narrow column.
 */
@Composable
fun RvOrderCard(
    title: String,
    status: String,
    modifier: Modifier = Modifier,
    orderId: String? = null,
    imageName: String? = null,
    stepsDone: Int? = null,
    steps: List<String> = listOf("Packed", "Shipped", "Delivered"),
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    details: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val shape = RvRadius.shapeCard
    val stackTrailing = LocalDensity.current.fontScale >= ORDER_CARD_STACK_SCALE
    // One outlined card holds the whole order: summary row, delivery progress, then any details.
    Column(
        modifier
            .fillMaxWidth()
            // Press first so the scale takes the ring with it.
            .then(if (onClick != null) Modifier.pressable(onClickLabel = "Open order", pressedScale = 0.985f, focusShape = shape, onClick = onClick) else Modifier)
            .clip(shape)
            .background(Rv.Background)
            .border(1.dp, Rv.Hairline12, shape)
            .padding(RvSpace.cardInner),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 56.dp, height = 70.dp).clip(RvRadius.shapeThumb).background(Rv.Surface)) {
                RvImage(imageName, Modifier.fillMaxSize(), fallback = MatteFallback)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = RvType.bodyStrong, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status, style = RvType.label, color = Rv.TextMuted)
                orderId?.let { Text(it, style = RvType.codeS, color = Rv.TextDim) }
                if (stackTrailing && trailing != null) Box(Modifier.padding(top = RvSpace.xs)) { trailing() }
            }
            if (!stackTrailing) trailing?.invoke()
        }
        if (stepsDone != null && steps.isNotEmpty()) RvStepProgress(steps, stepsDone)
        if (details != null) Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs), content = details)
    }
}

/** Font scale at which [RvOrderCard] moves its trailing price under the title (same as checkout's summary). */
private const val ORDER_CARD_STACK_SCALE = 1.5f

/**
 * Segmented step progress (3dp bars, Bone done / bone 20% to do) with Caption Dim labels. At a font
 * scale of 1.5 or more the three columns are too narrow for their words ("Delivere/d"), so one line
 * names the current step instead, the same words TalkBack reads.
 */
@Composable
fun RvStepProgress(steps: List<String>, done: Int, modifier: Modifier = Modifier) {
    val current = steps.getOrNull((done - 1).coerceAtLeast(0))
    val summary = if (done <= 0) "Order placed" else "$current, step ${done.coerceAtMost(steps.size)} of ${steps.size}"
    val oneLine = LocalDensity.current.fontScale >= ORDER_CARD_STACK_SCALE
    Column(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = summary },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            steps.indices.forEach { i ->
                Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(if (i < done) Rv.Bone else Rv.Bone.copy(alpha = 0.2f)))
            }
        }
        if (oneLine) {
            Text(summary, style = RvType.caption, color = Rv.TextMuted)
            return@Column
        }
        Row(Modifier.fillMaxWidth()) {
            steps.forEachIndexed { i, label ->
                Text(
                    label,
                    style = RvType.caption,
                    color = if (i < done) Rv.TextMuted else Rv.TextDim,
                    modifier = Modifier.weight(1f),
                    textAlign = when (i) {
                        0 -> androidx.compose.ui.text.style.TextAlign.Start
                        steps.lastIndex -> androidx.compose.ui.text.style.TextAlign.End
                        else -> androidx.compose.ui.text.style.TextAlign.Center
                    },
                )
            }
        }
    }
}

/** Initials avatar / DJ monogram: Surface 2 (or [background]) circle with a 10% ring and initials in narrow display (Title size), Muted. */
@Composable
fun RvMonogram(
    initials: String,
    modifier: Modifier = Modifier,
    size: Dp = 60.dp,
    background: Color = Rv.Surface,
    textStyle: TextStyle = RvType.title.copy(fontFamily = RvFonts.Narrow, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold),
) {
    Box(
        modifier.size(size).clip(CircleShape).background(background).border(1.dp, Rv.Hairline10, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials.uppercase().take(2), style = textStyle, color = Rv.TextMuted, maxLines = 1)
    }
}

/**
 * Membership card (Profile), one of the few filled cards in 2b: Surface 1, radius 24, 10% ring,
 * 20 padding, flat fill (no gradient).
 * Wordmark (RAVERS.IN, 14 tall) + [memberNumber] Mono Caption Muted ("No. 004471"); 56 avatar
 * ([avatar] slot, or [initials] on Surface 3); [name] Display M, shown as the member typed it; [subtitle] Label Muted
 * ("Bengaluru · member since Mar 2025"); [genres] as 28-tall Surface 3 Caption chips; [statsLine]
 * Label Muted ("14 nights · 3 cities · 2 drops").
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RvMembershipCard(
    name: String,
    initials: String,
    modifier: Modifier = Modifier,
    memberNumber: String? = null,
    subtitle: String? = null,
    genres: List<String> = emptyList(),
    statsLine: String? = null,
    avatar: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RvRadius.shapeCard
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline10, shape)
            .then(if (onClick != null) Modifier.pressable(pressedScale = 0.99f, focusShape = shape, onClick = onClick) else Modifier)
            .padding(RvSpace.cardInner),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "RAVERS.IN",
                style = RvType.label.copy(fontFamily = RvFonts.Narrow, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold),
                color = Rv.Text,
                modifier = Modifier.weight(1f).clearAndSetSemantics { },
            )
            memberNumber?.let { Text(it, style = RvType.codeS, color = Rv.TextMuted) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                if (avatar != null) avatar() else RvMonogram(initials, size = 56.dp, background = Rv.Surface3)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = RvType.displayM, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                subtitle?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
            }
        }
        if (genres.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) { genres.forEach { Chip(it) } }
        }
        statsLine?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
    }
}

/**
 * Next-pass strip (Party feed), one of the few filled cards in 2b: Surface 1, radius 24, 8% ring,
 * 12 padding; 44 thumb (radius 12, concentric with the card); [caption] Caption Dim ("Your next
 * pass · Sat, 9 PM") over [title] Body 600 ("Void Frequency", two lines then an ellipsis); trailing "Show QR" pill
 * (40 tall in a 48 touch target, Surface 3, 18 QR icon, Label 600). Never red: the feed's one red
 * moment belongs elsewhere.
 */
@Composable
fun RvNextPassStrip(
    caption: String,
    title: String,
    onShowQr: () -> Unit,
    modifier: Modifier = Modifier,
    imageName: String? = null,
    showQrLabel: String = "Show QR",
    onClick: (() -> Unit)? = null,
) {
    val shape = RvRadius.shapeCard
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pressable(onClickLabel = "Open pass", pressedScale = 0.99f, focusShape = shape, onClick = onClick) else Modifier)
            .clip(shape)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline8, shape)
            .padding(RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RvRadius.shapeThumb).background(Rv.Surface)) {
            RvImage(imageName, Modifier.fillMaxSize(), fallback = MatteFallback)
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(caption, style = RvType.caption, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Two lines: beside the pass pill a 360 screen leaves room for about ten letters a line.
            Text(title, style = RvType.bodyStrong, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(
            Modifier
                .heightIn(min = RvSpace.touch)
                .semantics { role = Role.Button }
                .pressable(onClickLabel = "$showQrLabel for $title", focusShape = CircleShape, onClick = onShowQr),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.height(40.dp).clip(CircleShape).background(Rv.Surface3).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(RvIcons.Qr, null, tint = Rv.Text, modifier = Modifier.size(18.dp))
                Text(showQrLabel, style = RvType.labelStrong, color = Rv.Text, maxLines = 1)
            }
        }
    }
}

/**
 * Pass tier tile (party detail sheet, so it stays filled): 150×86 and up, radius 24, 16 padding.
 * Default Surface 2 + 8% ring; selected Surface 3 + 1.5dp Bone ring (never red). [name] Label 600,
 * [price] Body 700 tabular, [availability] Caption Dim ("40 left"). Disabled (sold out) dims and
 * says so in [availability].
 */
@Composable
fun RvTierTile(
    name: String,
    price: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    availability: String? = null,
    enabled: Boolean = true,
) {
    val shape = RvRadius.shapeCard
    Column(
        modifier
            // Grows with the pass name ("Main Floor - Phase 1") instead of cutting it off.
            .widthIn(min = 150.dp, max = 228.dp)
            .heightIn(min = 86.dp)
            .clip(shape)
            .background(if (selected) Rv.Surface3 else Rv.Surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Rv.Bone else Rv.Hairline8, shape)
            .semantics { this.selected = selected }
            .pressable(enabled = enabled, role = Role.RadioButton, pressedScale = 0.98f, focusShape = shape, onClick = onClick)
            .padding(RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val c = if (enabled) Rv.Text else Rv.TextDim
        Text(name, style = RvType.labelStrong, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(price, style = RvType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = Tnum), color = c, maxLines = 1)
        Spacer(Modifier.weight(1f, fill = false))
        availability?.let { Text(it, style = RvType.caption, color = Rv.TextDim, maxLines = 1) }
    }
}

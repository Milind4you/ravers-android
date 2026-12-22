package com.ravers.app.core.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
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

// ───────────────────────── Top bars ─────────────────────────

/** Tab-root header (kept for existing call sites): routes to [RvRootTopBar]. [eyebrow] is ignored. */
@Composable
fun TabHeader(
    title: String,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") eyebrow: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) = RvRootTopBar(title = title, modifier = modifier, trailing = trailing)

/**
 * The small line under a tab-root title: the city on Party, the party on Community. Tappable when
 * [onClick] is set; [clickLabel] names the action for TalkBack ("Change city").
 */
data class ContextLine(val text: String, val onClick: (() -> Unit)?, val clickLabel: String?)

/** The context line never wraps: a long city or party name ends in an ellipsis. */
internal fun contextLineMaxLines(): Int = 1

/** The wordmark's width in a tab-root top bar. */
private val BarLogoWidth = 148.dp

/**
 * Top bar for a tab root (2b). Title in Display L, Title case, shrinking to fit ([AutoFitText]) so
 * trailing buttons keep their 48 touch at 200% font scale. Optional [contextLine] under it.
 * [logo] shows the RAVERS.IN wordmark in place of the title; TalkBack still reads [title].
 * [plannerSlot] keeps the far right free for the AI planner button, which floats above the tab
 * (`PlannerHost`), so it stays put while the page scrolls. [trailing] holds up to two [RvHeaderIconButton]s and one [RvOutlinedPill]. 16 margins, status bar
 * inset included.
 */
@Composable
fun RvRootTopBar(
    title: String,
    modifier: Modifier = Modifier,
    contextLine: ContextLine? = null,
    logo: Boolean = false,
    plannerSlot: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Column(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.s),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = RvSpace.touch), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(end = RvSpace.s), contentAlignment = Alignment.CenterStart) {
                if (logo) {
                    // Narrower only where the buttons leave less room.
                    BoxWithConstraints {
                        val width = minOf(BarLogoWidth, maxWidth)
                        RvWordmark(
                            Modifier
                                .offset(x = -wordmarkInset(width))
                                .clearAndSetSemantics { contentDescription = "RAVERS.IN, $title"; heading() },
                            width = width,
                        )
                    }
                } else {
                    AutoFitText(title, RvType.displayL, color = Rv.Text, modifier = Modifier.semantics { heading() })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                trailing()
                if (plannerSlot) Spacer(Modifier.size(RvSpace.touch))
            }
        }
        contextLine?.let { RvContextLine(it) }
    }
}

/**
 * Context line: 16 Venue pin in Signal red, the text in Label Muted (one line, ellipsis), then a 16
 * Expand icon when it opens a picker. 48 touch. Used under the Party title and in Community.
 */
@Composable
fun RvContextLine(line: ContextLine, modifier: Modifier = Modifier) {
    val onClick = line.onClick
    Row(
        modifier
            .heightIn(min = RvSpace.touch)
            .then(
                if (onClick != null) {
                    Modifier.pressable(role = Role.DropdownList, onClickLabel = line.clickLabel, focusShape = RvRadius.shapeThumb, onClick = onClick)
                } else Modifier,
            )
            .semantics(mergeDescendants = true) { contentDescription = line.text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(RvIcons.Venue, null, tint = Rv.Red, modifier = Modifier.size(16.dp))
        Text(
            line.text,
            style = RvType.label,
            color = Rv.TextMuted,
            maxLines = contextLineMaxLines(),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (onClick != null) Icon(RvIcons.Expand, null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
    }
}

/** Token balance: an [RvOutlinedPill] with the balance, then the "RT" mark in a red ring. Tappable when [onClick] is set. */
@Composable
fun RvTokenPill(balance: Long, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    RvOutlinedPill(
        text = RaveTokens.number(balance),
        onClick = onClick,
        modifier = modifier,
        contentDescription = "${RaveTokens.label(balance).lowercase()} left",
        trailingContent = {
            // The mark is a fixed 24 badge, so its glyphs are pinned in dp (no font scaling); the
            // balance beside it scales, and TalkBack reads the balance, not the mark.
            val markSize = with(LocalDensity.current) { 10.dp.toSp() }
            Box(Modifier.size(24.dp).clip(CircleShape).border(1.5.dp, Rv.Red, CircleShape), contentAlignment = Alignment.Center) {
                Text("RT", style = RvType.captionStrong.copy(fontSize = markSize, lineHeight = markSize), color = Rv.RedText, maxLines = 1)
            }
        },
    )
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

/**
 * Top bar for pushed screens: 48 back on the left, Title (18/600) centred, at most one 48 action
 * on the right ([actions]). Pass [onBack] = null to hide the back button.
 */
@Composable
fun RvTopBar(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String? = null,
    overImage: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Box(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(horizontal = RvSpace.xs),
    ) {
        if (onBack != null) BackButton(onBack, Modifier.align(Alignment.CenterStart), overImage = overImage)
        if (title != null) {
            Text(
                title,
                style = RvType.title,
                color = Rv.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 56.dp)
                    .semantics { heading() },
            )
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Pushed top bar under its 2a name. Same as [RvTopBar]. */
@Composable
fun RvPushedTopBar(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    overImage: Boolean = false,
    action: @Composable RowScope.() -> Unit = {},
) = RvTopBar(onBack, modifier, title, overImage, action)

/** Hairline divider (7%). */
@Composable
fun RvDivider(modifier: Modifier = Modifier, color: Color = Rv.Hairline7) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/**
 * Card (direction 2b). Outlined by default: Base fill, 1dp Hairline 12 ring, radius 24, 20 inner
 * padding. [filled] = true gives a Surface 2 fill with a Hairline 8 ring, for cards inside sheets,
 * dialogs or other filled surfaces, and the membership card and next-pass strip. Tappable when
 * [onClick] is set; it then scales to 0.98 on press (static under reduced motion).
 *
 * Older parameters still work and win over the 2b defaults: [shape], [color], [ring] and
 * [contentPadding] (which replaces [padding] on every side). No shadows, no coloured stripes.
 */
@Composable
fun RvCard(
    modifier: Modifier = Modifier,
    shape: Shape = RvRadius.shapeCard,
    color: Color? = null,
    contentPadding: PaddingValues? = null,
    onClick: (() -> Unit)? = null,
    ring: Color? = null,
    filled: Boolean = false,
    padding: Dp = RvSpace.cardInner,
    content: @Composable ColumnScope.() -> Unit,
) {
    val fill = color ?: if (filled) Rv.Surface else Rv.Background
    val outline = ring ?: if (filled) Rv.Hairline8 else Rv.Hairline12
    Column(
        modifier
            // Press first so the scale applies to the whole card (fill and ring), not just its content.
            .then(if (onClick != null) Modifier.pressable(pressedScale = PRESS_SCALE, focusShape = shape, onClick = onClick) else Modifier)
            .clip(shape)
            .background(fill)
            .border(1.dp, outline, shape)
            .padding(contentPadding ?: PaddingValues(padding)),
        content = content,
    )
}

/**
 * A grouped list (2b): a full-width [RvCard] (outlined on the page, [filled] inside sheets) with 20
 * side and 4 top and bottom padding. Rows inside are [RvListRow]s, separated by [RvDivider]s.
 */
@Composable
fun RvMenuCard(modifier: Modifier = Modifier, filled: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    RvCard(
        modifier.fillMaxWidth(),
        filled = filled,
        contentPadding = PaddingValues(horizontal = RvSpace.cardInner, vertical = RvSpace.xs),
        content = content,
    )
}

/** Rupee price with tabular figures (Body 600), with an optional struck-through compare-at price. */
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
                style = RvType.monoS.copy(textDecoration = TextDecoration.LineThrough),
                color = Rv.TextDim,
                modifier = Modifier.semantics { contentDescription = "was ${Fmt.rupees(it)}" },
            )
        }
    }
}

// ───────────────────────── Tags & chips ─────────────────────────

/** Small pill over imagery (date pill, stock pill): black 65–70%, Caption 600, 24–28 tall. */
@Composable
fun ImagePill(text: String, modifier: Modifier = Modifier, height: Dp = 24.dp, alpha: Float = 0.7f) {
    Box(
        modifier
            // A minimum, so the label grows the pill at large font sizes instead of being clipped.
            .heightIn(min = height)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = alpha))
            // 2 top and bottom so a grown (200% font) label never touches the pill's edge.
            .padding(horizontal = 10.dp, vertical = RvSpace.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.captionStrong, color = Rv.Text, maxLines = 1)
    }
}

/** Small static capsule label (genres, statuses): 28 tall, Surface 3, Caption. Shown as passed (no caps). */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, background: Color = Rv.Surface3, color: Color = Rv.Text) {
    Box(
        modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.caption, color = color, maxLines = 1)
    }
}

/**
 * Selectable chip: 36 visible, 48 touch, full radius, Label 14. Selected: Bone fill, Ink 600 text
 * (optional 16 check with [showCheck]). Default: 14% ring, Muted text. Pressed: bone 12%.
 * Never red. [dropdown] ends it with a 16 Expand icon (a chip that opens a picker).
 * [role]: Checkbox for multi-select (default), RadioButton for single choice, Tab for page tabs.
 */
@Composable
fun SelectChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    role: Role = Role.Checkbox,
    showCheck: Boolean = false,
    dropdown: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill by animateColorAsState(
        when {
            selected -> Rv.Text
            pressed -> Rv.StateLayer
            else -> Color.Transparent
        },
        RvMotion.tween(RvMotion.MICRO), label = "chipFill",
    )
    val content = when {
        !enabled -> Rv.TextDim
        selected -> Rv.Ink
        else -> Rv.TextMuted
    }
    val haptics = rememberHaptics()
    Box(
        modifier
            .heightIn(min = RvSpace.touch)
            .semantics { this.selected = selected }
            .pressable(enabled = enabled, role = role, pressedScale = 0.96f, focusShape = CircleShape, interactionSource = interaction) {
                haptics.tick()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(36.dp)
                .clip(CircleShape)
                .background(fill)
                .then(if (!selected) Modifier.border(1.dp, Rv.Hairline14, CircleShape) else Modifier)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showCheck && selected) Icon(RvIcons.Done, null, tint = content, modifier = Modifier.size(16.dp))
            Text(text, style = if (selected) RvType.labelStrong else RvType.label, color = content, maxLines = 1)
            if (dropdown) Icon(RvIcons.Expand, null, tint = content, modifier = Modifier.size(16.dp))
        }
    }
}

/** A chip that opens a picker ("Size: M ▾"). Selected (bone) when [value] is set. */
@Composable
fun RvDropdownChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) =
    SelectChip(text, selected, modifier, role = Role.DropdownList, dropdown = true, onClick = onClick)

/** Bookmark toggle (kept for compatibility; prefer driving it from BookmarkStore). */
@Composable
fun SaveButton(modifier: Modifier = Modifier) {
    var isSaved by remember { mutableStateOf(false) }
    CircleIconButton(
        symbol = if (isSaved) "rv.save.fill" else "rv.save",
        modifier = modifier,
        size = 36.dp,
        iconSize = 18.dp,
        background = Color.Black.copy(alpha = 0.6f),
        bordered = false,
        contentDescription = if (isSaved) "Saved" else "Save",
        onClick = { isSaved = !isSaved },
    )
}

// ───────────────────────── Cards (model-bound wrappers) ─────────────────────────

/**
 * Product tile for a [Product] (2a): 4:5 image radius 16, name Label 600, price Label Muted,
 * optional [stockLabel] pill ("Only M left"). The image carries "product-image-<id>".
 */
@Composable
fun ProductCard(
    product: Product,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    isWishlisted: Boolean? = null,
    onToggleWishlist: (() -> Unit)? = null,
    stockLabel: String? = null,
) {
    RvProductCard(
        name = Fmt.displayName(product.name),
        price = product.price,
        imageName = product.imageName,
        modifier = modifier,
        compareAt = product.compareAtPrice,
        stockLabel = stockLabel,
        sharedElementKey = "product-image-${product.id}",
        isSaved = isWishlisted,
        onToggleSave = onToggleWishlist,
        onClick = onClick,
    )
}

/** A neutral matte used when an event image asset is missing (Surface 2, no red wash). */
val EventFallbackBrush: Brush
    get() = RvGradient.fallback

/**
 * Party card for an [Event] (2a): routes to [RvPartyCard]. [height] is the image height
 * (clamped to the spec's 168–196 when it is larger, for old call sites that passed 300).
 */
@Composable
fun EventCard(
    event: Event,
    modifier: Modifier = Modifier,
    isSaved: Boolean = false,
    onSave: () -> Unit = {},
    height: Dp = 196.dp,
    onClick: (() -> Unit)? = null,
) {
    RvPartyCard(
        title = Fmt.displayName(event.name),
        venue = event.distanceKm?.let { "${event.venue} · ${"%.1f".format(it)} km" } ?: "${event.venue}, ${event.city}",
        dateLabel = Fmt.partyDate(event.date),
        imageName = event.imageName,
        modifier = modifier,
        details = event.genres.take(3).joinToString(", ").takeIf { it.isNotBlank() },
        fromPrice = event.fromPrice.takeIf { it > 0 },
        isSaved = isSaved,
        onToggleSave = onSave,
        imageHeight = height.coerceIn(168.dp, 196.dp),
        sharedElementKey = "event-image-${event.id}",
        onClick = onClick,
    )
}

/** Date pill over an event image: "Sat 28 Nov · 9 PM", black 65%, Caption 600, 28 tall. */
@Composable
fun DateReadout(event: Event, modifier: Modifier = Modifier) {
    ImagePill(Fmt.partyDate(event.date), modifier, height = 28.dp, alpha = 0.65f)
}


package com.ravers.app.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

// Direction 2b brand pieces: eyebrow, section header, header buttons, outlined pill, tag,
// feature row, share card and the closing sign-off. Spec: docs/design-system-2b.md.

// ───────────────────────── Copy ─────────────────────────

/** The closing sign-off at the end of Party, Partner and Shop. RAVERS's own words; the owner may change them. */
object SignOffCopy {
    val lines = listOf("Find your night.", "Find your people.", "Dance till sunrise.")
    const val tagline = "Made in India for the love of techno."
}

/** The "Bring your crew" share card on Partner. RAVERS's own words; the owner may change them. */
object ShareCopy {
    const val eyebrow = "RAVERS.IN"
    const val headline = "Bring your crew"
    const val body = "Parties are better with your people."
    const val prompt = "Know someone who should be here?"
    const val action = "Share"
    /** What the share sheet sends when there is no group invite to pass on. No link: the app has none yet. */
    const val message = "Parties are better with your people. Find your night on RAVERS.IN."
}

// ───────────────────────── Labels ─────────────────────────

/**
 * Eyebrow: [text] in spaced capitals (Eyebrow style, Signal text
 * colour). Pass natural case; it is uppercased here and read aloud as [contentDescription] (the text
 * as written by default). One line, ellipsis. Only something live passes `dot = true`, which
 * puts a 6dp Signal dot in front. A status that is not live passes [color] = Muted.
 */
@Composable
fun RvEyebrow(
    text: String,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
    color: Color = Rv.RedText,
    contentDescription: String = text,
) {
    Row(
        modifier.clearAndSetSemantics { this.contentDescription = contentDescription },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        if (dot) Box(Modifier.size(6.dp).clip(CircleShape).background(Rv.Red))
        Text(text.uppercase(), style = RvType.eyebrow, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Section head: [title] in Title style (Bone, a heading for TalkBack), an optional [subtitle] in Label
 * Muted 4 below it, and an optional trailing [actionLabel] in Muted ("See all"). [top] is the gap above
 * the title (the 32 section gap; pass 0 when the head opens the page) and [bottom] the gap below the
 * last line (16). The action keeps its 48 touch box but is centred on the title inside those gaps, so
 * it adds no height and the gaps read as set.
 */
@Composable
fun RvSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionButton: Boolean = false,
    top: Dp = RvSpace.section,
    bottom: Dp = RvSpace.l,
) {
    val action = if (actionLabel != null && onAction != null) actionLabel to onAction else null
    Layout(
        content = {
            Text(
                title,
                style = RvType.title,
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) Text(subtitle, style = RvType.label, color = Rv.TextMuted, modifier = Modifier.layoutId(SubtitleId))
            if (action != null) {
                if (actionButton) {
                    RvButton(
                        action.first, action.second, Modifier.layoutId(ActionId),
                        variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false,
                        contentDescription = "${action.first}, $title",
                    )
                } else {
                    TextAction(action.first, action.second, Modifier.layoutId(ActionId), color = Rv.TextMuted, contentDescription = "${action.first}, $title")
                }
            }
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val actionPlaceable = measurables.firstOrNull { it.layoutId == ActionId }?.measure(loose)
        val gap = if (actionPlaceable != null) RvSpace.s.roundToPx() else 0
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
        val textWidth = (width - (actionPlaceable?.width ?: 0) - gap).coerceAtLeast(0)
        val titlePlaceable = measurables.first().measure(loose.copy(maxWidth = textWidth))
        val subPlaceable = measurables.firstOrNull { it.layoutId == SubtitleId }?.measure(loose.copy(maxWidth = textWidth))
        val subGap = if (subPlaceable != null) RvSpace.xs.roundToPx() else 0
        val topPx = top.roundToPx()
        val textHeight = titlePlaceable.height + subGap + (subPlaceable?.height ?: 0)
        // Centre the action on the title. When [top] is too small to hold its overhang, push everything down.
        val overhang = actionPlaceable?.let { ((it.height - titlePlaceable.height) / 2).coerceAtLeast(0) } ?: 0
        val shift = (overhang - topPx).coerceAtLeast(0)
        val titleY = topPx + shift
        val height = titleY + maxOf(textHeight, titlePlaceable.height + overhang) + bottom.roundToPx()
        layout(width, height) {
            titlePlaceable.place(0, titleY)
            subPlaceable?.place(0, titleY + titlePlaceable.height + subGap)
            actionPlaceable?.place(width - actionPlaceable.width, titleY + (titlePlaceable.height - actionPlaceable.height) / 2)
        }
    }
}

private const val SubtitleId = "subtitle"
private const val ActionId = "action"

/**
 * Tag (BETA, NEW, SOON): 1dp Hairline 14 pill ring, spaced capitals in Muted. Pass natural case
 * ("Soon"); it is shown uppercase and read as [contentDescription] (the text as written by default).
 * Never purple, never filled. [dot] adds the 6dp Signal live dot before the text, only for something
 * happening right now (a party that is on).
 */
@Composable
fun RvTag(
    text: String,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
    contentDescription: String = text,
    status: Boolean = false,
) {
    // [status] marks a held state ("Your pass"): a soft Success fill and a tick instead of an outline,
    // so it reads as a fact about you, not a button to press.
    val ink = if (status) Rv.Success else Rv.TextMuted
    Row(
        modifier
            .clearAndSetSemantics { this.contentDescription = contentDescription }
            .then(
                if (status) Modifier.background(Rv.Success.copy(alpha = 0.14f), RvRadius.shapePill)
                else Modifier.border(1.dp, Rv.Hairline14, RvRadius.shapePill),
            )
            // The tracking adds space after the last letter, so the end side gets 2 less to look centred.
            .padding(start = RvSpace.s, end = RvSpace.s - RvSpace.xxs, top = RvSpace.xxs, bottom = RvSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs + RvSpace.xxs),
    ) {
        if (dot) Box(Modifier.size(6.dp).clip(CircleShape).background(Rv.Red))
        if (status) Icon(RvIcons.Done, null, tint = ink, modifier = Modifier.size(12.dp))
        Text(text.uppercase(), style = RvType.eyebrow, color = ink, maxLines = 1)
    }
}

// ───────────────────────── Header controls ─────────────────────────

/**
 * Round header button: 44 circle, 1dp Hairline 12 ring, 22 Bone [icon], in a 48 touch target.
 * [dot] adds an 8dp Signal dot top-right with a 2dp black ring; colour alone means nothing to
 * TalkBack, so pass [dotDescription] ("3 items", "New") when the dot carries meaning.
 */
@Composable
fun RvHeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
    dotDescription: String? = null,
) {
    Box(
        modifier
            .size(RvSpace.touch)
            // Click first (outer), then the cleared node: clearing drops semantics set inside it, so
            // the click action must sit outside to stay reachable by TalkBack.
            .pressable(pressedScale = 0.94f, focusShape = CircleShape, onClick = onClick)
            .clearAndSetSemantics {
                this.contentDescription = contentDescription
                role = Role.Button
                if (dot && dotDescription != null) stateDescription = dotDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(44.dp).border(1.dp, Rv.Hairline12, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Rv.Text, modifier = Modifier.size(22.dp))
            if (dot) {
                // 8dp dot + 2dp black ring = 12; its centre sits on the circle's 45° edge.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Rv.Background)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(Rv.Red),
                )
            }
        }
    }
}

/**
 * Outlined pill (the token balance and similar): 44 tall, full radius, 1dp Hairline 14 ring,
 * Label 600 Bone with tabular figures, optional 16 [leading] icon. Tappable (48 touch) when
 * [onClick] is set. [contentDescription] replaces the spoken text ("1,240 Rave Tokens left").
 */
@Composable
fun RvOutlinedPill(
    text: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    contentDescription: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier
            .heightIn(min = if (onClick != null) RvSpace.touch else 44.dp)
            // Click outside the cleared node so its action survives (see RvHeaderIconButton).
            .then(if (onClick != null) Modifier.pressable(pressedScale = PRESS_SCALE, focusShape = CircleShape, onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                this.contentDescription = contentDescription ?: text
                if (onClick != null) role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .heightIn(min = 44.dp)
                .widthIn(min = 44.dp)
                .border(1.dp, Rv.Hairline14, RvRadius.shapePill)
                .padding(
                    start = when { leadingContent != null -> RvSpace.s; leading != null -> RvSpace.m; else -> RvSpace.l },
                    end = if (trailingContent != null) RvSpace.s else RvSpace.l,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.CenterHorizontally),
        ) {
            leading?.let { Icon(it, null, tint = Rv.Text, modifier = Modifier.size(16.dp)) }
            leadingContent?.invoke()
            // One line; a long balance at 200% font scale ends in an ellipsis rather than spilling.
            Text(text, style = RvType.labelStrong.copy(fontFeatureSettings = "tnum"), color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            trailingContent?.invoke()
        }
    }
}

// ───────────────────────── Rows and cards ─────────────────────────

/**
 * Feature entry ("Nearby", "Host a rave", "Your passes"): an outlined card row with a 40 circle
 * holding a 22 Signal [icon], [title] in Title style plus an optional [tag], [body] in Label Muted
 * and a trailing chevron. Read as one item by TalkBack. Text wraps at large font sizes.
 * With [onClick] null the row is a static card (no chevron, no press), for entries that are not
 * open yet ("Nearby", tagged Soon).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RvFeatureRow(
    icon: ImageVector,
    title: String,
    body: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    RvCard(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            Box(Modifier.size(40.dp).border(1.dp, Rv.Hairline12, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Rv.Red, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                // Flow, not Row: at large font sizes the tag drops under the title instead of
                // squeezing it into a mid-word break.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
                ) {
                    Text(title, style = RvType.title, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically))
                    tag?.let { RvTag(it, Modifier.align(Alignment.CenterVertically)) }
                }
                Text(body, style = RvType.label, color = Rv.TextMuted)
            }
            if (onClick != null) Icon(RvIcons.ChevronRight, null, tint = Rv.TextDim, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Share card: outlined, hero padding. [eyebrow] (red dot), [headline] in Title style, [body] in
 * Label Muted, a hairline, then [prompt] beside a small Secondary "Share" pill that calls [onShare].
 */
@Composable
fun RvShareCard(
    eyebrow: String,
    headline: String,
    body: String,
    prompt: String,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RvCard(modifier.fillMaxWidth(), padding = RvSpace.cardHero) {
        RvEyebrow(eyebrow)
        Spacer(Modifier.height(RvSpace.m))
        Text(headline, style = RvType.title, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(RvSpace.xs))
        Text(body, style = RvType.label, color = Rv.TextMuted)
        RvDivider(Modifier.padding(vertical = RvSpace.l), color = Rv.Hairline12)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Text(prompt, style = RvType.label, color = Rv.Text, modifier = Modifier.weight(1f))
            RvButton(
                ShareCopy.action,
                onShare,
                variant = RvButtonVariant.Secondary,
                size = RvButtonSize.Small,
                leadingSymbol = "rv.share",
                fillWidth = false,
            )
        }
    }
}

// ───────────────────────── Sign-off ─────────────────────────

/** The logo art has a margin left of the R; shift it left by this so the R lines up with the text. */
internal fun wordmarkInset(width: Dp): Dp = width * (46f / 800f)

/** The RAVERS.IN wordmark (the bundled logo art, cropped to its lettering). [width] sets its size. */
@Composable
fun RvWordmark(modifier: Modifier = Modifier, width: Dp = 112.dp) {
    RvImage(
        "subscription-logo",
        modifier.width(width).height(width * 0.27f),
        contentScale = ContentScale.Crop,
        contentDescription = "RAVERS.IN",
    )
}

/**
 * Closing sign-off for Party, Partner and Shop: 64 above, [lines] (3 to 4 short lines) in the
 * 40sp sign-off display style in Bone, then [tagline] in Label Muted ending in a small red heart,
 * then the wordmark. Lines may wrap at large font sizes. The scrolling root still pads its end by
 * the floating bar's inset; this block only adds a 48 bottom gap.
 */
@Composable
fun RvSignOff(
    lines: List<String>,
    tagline: String,
    modifier: Modifier = Modifier,
    showWordmark: Boolean = true,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(top = RvSpace.signOffTop, bottom = RvSpace.block)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            lines.joinToString("\n"),
            style = RvType.displaySignOff,
            color = Rv.Text,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(RvSpace.l))
        val heartId = "heart"
        Text(
            buildAnnotatedString {
                append(tagline)
                append(' ')
                appendInlineContent(heartId, " ")
            },
            style = RvType.label,
            color = Rv.TextMuted,
            inlineContent = mapOf(
                heartId to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
                    Icon(RvIcons.Heart, null, tint = Rv.Red)
                },
            ),
            modifier = Modifier.clearAndSetSemantics { contentDescription = tagline },
        )
        if (showWordmark) {
            Spacer(Modifier.height(RvSpace.xl))
            RvWordmark(Modifier.offset(x = -wordmarkInset(112.dp)))
        }
    }
}

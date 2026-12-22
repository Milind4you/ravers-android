package com.ravers.app.features.party

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.Pass
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.PASS_GST_NOTE
import com.ravers.app.features.checkout.withPassGst

/** Whether [pass] can still be bought (null remaining means no limit is shown). */
internal fun passOpen(pass: Pass): Boolean = (pass.remaining ?: 1) > 0

/**
 * The pass the Get button books: [pickedId] when it is among [passes] and still open, else the cheapest open one,
 * else null (everything sold out).
 */
internal fun chosenPass(passes: List<Pass>, pickedId: String?): Pass? =
    passes.firstOrNull { it.id == pickedId && passOpen(it) } ?: passes.filter(::passOpen).minByOrNull { it.price }

/**
 * Pick a pass and buy it, right where people are looking: the Passes tab (every pass) and the Venue tab (the
 * passes of the zone they tapped). Rows are radio choices; sold-out rows can't be picked. With [onBuy] null
 * (sales closed, not for sale) the rows only inform and there is no button.
 *
 * 2b: the rows sit on the page, so they are outlined (Base, Hairline 12, radius 24 like the page's cards). The picked row steps up to a
 * Surface 2 fill with a 1.5dp Bone ring and a bone radio; red is kept for the Get pill, the page's one main action.
 */
/**
 * The group pass promise as a heading: red QR icon, "One QR admits your crew" in Title and a Label
 * Muted line. Opens every pass picker so the crew promise is read before the price.
 */
@Composable
internal fun GroupPassHeader(subtitle: String = "Your crew walks in on one pass", modifier: Modifier = Modifier) {
    Row(
        modifier.semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Icon(RvIcons.Qr, null, tint = Rv.Red, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text("One QR admits your crew", style = RvType.title, color = Rv.Text)
            Text(subtitle, style = RvType.label, color = Rv.TextMuted)
        }
    }
}

@Composable
internal fun PassChooser(
    passes: List<Pass>,
    plan: VenuePlan?,
    pickedId: String?,
    onPick: (String) -> Unit,
    onBuy: ((Pass) -> Unit)?,
    busy: Boolean,
    modifier: Modifier = Modifier,
) {
    val sorted = passes.sortedBy { it.price }
    val chosen = if (onBuy != null) chosenPass(sorted, pickedId) else null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        if (onBuy != null) GroupPassHeader("Your crew walks in on one pass. You pick how many at checkout.")
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            sorted.forEach { pass ->
                PassRow(
                    pass = pass,
                    plan = plan,
                    selected = chosen?.id == pass.id,
                    choosable = onBuy != null && passOpen(pass),
                    onPick = { onPick(pass.id) },
                )
            }
        }
        if (sorted.any { it.price > 0 }) Text(PASS_GST_NOTE, style = RvType.caption, color = Rv.TextMuted)
        if (onBuy != null) {
            RvButton(
                if (chosen != null) "Get ${chosen.name} · ${Fmt.rupees(withPassGst(chosen.price))}" else "Sold out",
                { chosen?.let(onBuy) },
                enabled = chosen != null && !busy,
                leadingSymbol = "ticket",
                disabledReason = when {
                    chosen == null -> "Every pass here is sold out."
                    busy -> "Updating your passes…"
                    else -> null
                },
            )
        }
    }
}

@Composable
private fun PassRow(pass: Pass, plan: VenuePlan?, selected: Boolean, choosable: Boolean, onPick: () -> Unit) {
    val soldOut = !passOpen(pass)
    val remaining = pass.remaining
    val shape = RvRadius.shapeCard
    val left = when {
        remaining == null -> null
        soldOut -> "Sold out"
        remaining <= 20 -> "Only $remaining left"
        else -> "$remaining left"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .then(if (selected) Modifier.background(Rv.Surface) else Modifier)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Rv.Bone else Rv.Hairline12, shape)
            .then(
                if (choosable) {
                    Modifier
                        .semantics { this.selected = selected }
                        .pressable(role = Role.RadioButton, pressedScale = 0.98f, focusShape = shape, onClick = onPick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(pass.name, Fmt.rupees(withPassGst(pass.price)), left).joinToString(", ")
                    }
                },
            )
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        if (choosable || selected) {
            // A radio mark: bone ring and dot when picked, a quiet ring otherwise. Never red for selection.
            Box(
                Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) Rv.Bone else Rv.TextDim, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(Rv.Bone))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(pass.name, style = RvType.bodyStrong, color = if (soldOut) Rv.TextDim else Rv.Text)
            pass.detail?.let { Text(it, style = RvType.label, color = if (soldOut) Rv.TextDim else Rv.TextMuted) }
            plan?.let {
                val zone = it.zoneFor(pass)
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(zone.color))
                    Text("Stands in ${zoneTitle(zone.name)}", style = RvType.caption, color = Rv.TextDim)
                }
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Price(withPassGst(pass.price), color = if (soldOut) Rv.TextDim else Rv.Text)
            left?.let {
                Text(
                    it,
                    style = if (soldOut) RvType.captionStrong else RvType.caption,
                    color = when {
                        soldOut -> Rv.TextMuted
                        remaining != null && remaining <= 20 -> Rv.Warning
                        else -> Rv.TextDim
                    },
                )
            }
        }
    }
}

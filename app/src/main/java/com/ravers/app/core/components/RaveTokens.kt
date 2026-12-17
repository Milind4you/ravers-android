package com.ravers.app.core.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.R
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * Event tokens are called Rave Tokens (1 token = ₹1). Their symbol is the app's "AV" mark on a coin.
 * Copy rules (docs/redesign/AUDIT-2-wallet-and-app.md §B): say "load" not "top up",
 * "left" not "balance", never "deposit"/"earn"; never show ₹ next to a token amount.
 */
object RaveTokens {
    /** The product name, for titles and prose. */
    const val NAME = "Rave Tokens"
    /** The unit beside a number (sentence case in 2a). */
    const val UNIT = "tokens"
    const val WALLET = "Rave Tokens"
    const val RATE_NOTE = "1 Rave Token = ₹1"
    const val EXPIRY_NOTE = "Your Rave Tokens stay valid for 1 year after your last load."
    const val LOAD_NOTICE = "Rave Tokens can be used at any RAVERS.IN party and in the store. They stay valid for 1 year after your last load and are not refundable."
    /** Page 3 of the intro. */
    const val INTRO_SPEND_COPY = "$RATE_NOTE. Use them at any RAVERS.IN party and in the store. They stay valid for 1 year after your last load. They can't be refunded."

    /** Indian grouping without a currency sign: 1,23,456 (negative keeps a leading minus). */
    fun number(amount: Long): String {
        val digits = if (amount == Long.MIN_VALUE) "9223372036854775808" else kotlin.math.abs(amount).toString()
        val grouped = if (digits.length <= 3) digits else {
            val head = digits.dropLast(3)
            head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
        }
        return (if (amount < 0) "\u2212" else "") + grouped // a true minus sign, not a hyphen
    }

    /** "1,400 tokens" (singular "1 token"). */
    fun label(amount: Long): String = "${number(amount)} ${unit(amount)}"

    fun unit(amount: Long): String = if (kotlin.math.abs(amount) == 1L) "token" else UNIT
}

/** The Rave Token symbol: the app's "AV" mark struck on a dark coin with a bone hairline rim (no red: red is kept for the one action per screen). */
@Composable
fun RaveTokenSymbol(size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Rv.Surface2, Rv.Background)))
            .border((size.value / 14f).coerceAtLeast(1f).dp, Rv.Hairline14, CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        // The vector's glyph spans about half its 108dp canvas: scale it up to fill the coin face.
        Image(
            painterResource(R.drawable.ic_brand_mark_mono),
            contentDescription = null,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Rv.Text),
            modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.45f; scaleY = 1.45f },
        )
    }
}

/** A Rave Token amount: coin symbol, number in [numberStyle], unit in mono, baseline-aligned. */
@Composable
fun RaveTokenAmount(
    amount: Long,
    modifier: Modifier = Modifier,
    numberStyle: TextStyle = RvType.price,
    unitStyle: TextStyle = RvType.caption,
    color: Color = Rv.Text,
    unitColor: Color = Rv.TextMuted,
    signed: Boolean = false,
    showSymbol: Boolean = true,
) {
    val sign = if (signed && amount > 0) "+" else ""
    Row(
        modifier.clearAndSetSemantics { contentDescription = sign + RaveTokens.label(amount) },
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showSymbol) {
            val symbolSize = (numberStyle.fontSize.value * 0.9f).coerceIn(14f, 40f).dp
            RaveTokenSymbol(symbolSize, Modifier.padding(end = RvSpace.xxs))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(sign + RaveTokens.number(amount), style = numberStyle, color = color, modifier = Modifier.alignByBaseline(), maxLines = 1)
            Text(RaveTokens.unit(amount), style = unitStyle, color = unitColor, modifier = Modifier.alignByBaseline(), maxLines = 1)
        }
    }
}

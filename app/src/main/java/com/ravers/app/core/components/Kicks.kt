package com.ravers.app.core.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * Event tokens are called KICKS (1 KICK = ₹1); the wallet is THE CRATE.
 * Copy rules (docs/redesign/AUDIT-2-wallet-and-app.md §B): say "LOAD" not "top up",
 * "left" not "balance", never "deposit"/"earn"; never show ₹ next to a KICKS amount.
 */
object Kicks {
    const val UNIT = "KICKS"
    const val WALLET = "THE CRATE"
    const val RATE_NOTE = "1 KICK = ₹1"
    const val EXPIRY_NOTE = "Unused KICKS expire when the set ends."

    /** Indian grouping without a currency sign: 1,23,456 (negative keeps a leading minus). */
    fun number(amount: Long): String {
        val digits = if (amount == Long.MIN_VALUE) "9223372036854775808" else kotlin.math.abs(amount).toString()
        val grouped = if (digits.length <= 3) digits else {
            val head = digits.dropLast(3)
            head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
        }
        return (if (amount < 0) "-" else "") + grouped
    }

    /** "1,400 KICKS" (singular "1 KICK"). */
    fun label(amount: Long): String = "${number(amount)} ${unit(amount)}"

    fun unit(amount: Long): String = if (kotlin.math.abs(amount) == 1L) "KICK" else UNIT
}

/** A KICKS amount: number in [numberStyle], unit in mono, baseline-aligned. */
@Composable
fun KicksAmount(
    amount: Long,
    modifier: Modifier = Modifier,
    numberStyle: TextStyle = RvType.price,
    unitStyle: TextStyle = RvType.monoS,
    color: Color = Rv.Text,
    unitColor: Color = Rv.TextMuted,
    signed: Boolean = false,
) {
    val sign = if (signed && amount > 0) "+" else ""
    Row(
        modifier.clearAndSetSemantics { contentDescription = sign + Kicks.label(amount) },
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Text(sign + Kicks.number(amount), style = numberStyle, color = color, modifier = Modifier.alignByBaseline(), maxLines = 1)
        Text(Kicks.unit(amount), style = unitStyle, color = unitColor, modifier = Modifier.alignByBaseline(), maxLines = 1)
    }
}

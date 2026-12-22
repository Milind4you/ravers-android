package com.ravers.app.features.profile

import com.ravers.app.core.components.RvAutofill
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvSwitchRow
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFonts
import com.ravers.app.core.theme.RvType

/** "Milind Sharma" → "MS"; falls back to a person glyph when there's no name. */
internal fun monogram(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()

/** Round avatar (2a): the primary photo when there is one, otherwise narrow-display initials on Surface 3 with a 10% ring. */
@Composable
internal fun ProfileAvatar(name: String, photo: ByteArray?, modifier: Modifier = Modifier, size: Dp = 88.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Rv.Surface3)
            .border(1.dp, Rv.Hairline10, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val initials = monogram(name)
        if (photo != null) {
            RvImage(null, Modifier.matchParentSize(), bytes = photo, contentDescription = null)
        } else if (initials.isNotEmpty()) {
            Text(
                initials,
                style = if (size >= 72.dp) RvType.displayM else RvType.title.copy(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold),
                color = Rv.TextMuted,
                maxLines = 1,
            )
        } else {
            Icon(RvIcons.of("person.fill"), null, tint = Rv.TextDim, modifier = Modifier.size(size * 0.4f))
        }
    }
}

/**
 * Tappable navigation row, drawn by the core [RvListRow]: 40dp icon tile, Body title, Caption Dim
 * subtitle and a chevron. A red [tint] marks the row as destructive (Signal-text title and icon);
 * [iconTint] is kept for source compatibility but icons are bone (red is never decoration).
 */
@Composable
internal fun MenuRow(
    symbol: String?,
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    tint: Color = Rv.Text,
    @Suppress("UNUSED_PARAMETER") iconTint: Color = tint,
    trailing: String? = "chevron.right",
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val destructive = tint == Rv.Red || tint == Rv.RedText
    val custom = trailing != null && trailing != "chevron.right" && trailing != "rv.chevron.right"
    RvListRow(
        title = title,
        subtitle = subtitle,
        symbol = if (icon == null) symbol else null,
        icon = icon,
        destructive = destructive,
        showChevron = trailing != null,
        enabled = enabled,
        onClick = onClick,
        trailing = if (custom) {
            { Icon(RvIcons.of(trailing!!), null, tint = Rv.TextDim, modifier = Modifier.size(20.dp)) }
        } else null,
    )
}

/** 7% hairline between rows; inset past the 40dp icon tile and its 14dp gap. */
@Composable
internal fun MenuDivider(inset: Boolean = true) =
    RvDivider(Modifier.padding(start = if (inset) 54.dp else 0.dp))

/** A whole-row switch (Role.Switch, 64dp row), disabled until settings have loaded. */
@Composable
internal fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    RvSwitchRow(title = title, checked = checked, onCheckedChange = onChange, subtitle = subtitle, enabled = enabled)
}

/**
 * Text field (2a), drawn by the core [RvTextField]: Label Muted above, 52dp Surface 1 field, Body
 * text, Dim placeholder, Caption [hint] below or an [error] in Signal text (announced). Single-line
 * fields offer IME Next. [icon] is kept for source compatibility; 2a inputs carry no leading glyph.
 */
@Composable
internal fun LabeledField(
    label: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") icon: ImageVector? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    hint: String? = null,
    error: String? = null,
    autofill: RvAutofill? = null,
) {
    RvTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        autofill = autofill,
        label = label,
        placeholder = placeholder,
        helper = hint,
        error = error,
        enabled = enabled,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 4,
        maxLines = if (singleLine) 1 else 8,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            capitalization = capitalization,
            autoCorrectEnabled = !singleLine,
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default,
        ),
    )
}

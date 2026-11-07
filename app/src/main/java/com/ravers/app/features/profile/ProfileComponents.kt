package com.ravers.app.features.profile

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/** "Milind Sharma" → "MS"; falls back to a person glyph when there's no name. */
internal fun monogram(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()

/** Round avatar: the primary photo when there is one, otherwise a Syne monogram. */
@Composable
internal fun ProfileAvatar(name: String, photo: ByteArray?, modifier: Modifier = Modifier, size: Dp = 88.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Rv.Surface2)
            .border(1.5.dp, Rv.Red.copy(alpha = 0.7f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val initials = monogram(name)
        val fallback: @Composable (Modifier) -> Unit = {
            Box(it, contentAlignment = Alignment.Center) {
                if (initials.isNotEmpty()) {
                    Text(initials, style = if (size >= 72.dp) RvType.displayM else RvType.displayS, color = Rv.Text)
                } else {
                    Icon(RvIcons.of("person.fill"), null, tint = Rv.TextDim, modifier = Modifier.size(size * 0.4f))
                }
            }
        }
        if (photo != null) {
            RvImage(null, Modifier.matchParentSize(), bytes = photo, contentDescription = null)
        } else {
            fallback(Modifier.matchParentSize())
        }
    }
}

/** A grouped list surface; rows inside are separated with [RvDivider]. */
@Composable
internal fun MenuCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    RvCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp), content = content)
}

/** Tappable navigation row: icon, title, optional subtitle and a chevron. */
@Composable
internal fun MenuRow(
    symbol: String?,
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    tint: Color = Rv.Text,
    iconTint: Color = tint,
    trailing: String? = "chevron.right",
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .pressable(enabled = enabled, pressedScale = 1f, onClick = onClick)
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val vector = icon ?: symbol?.let { RvIcons.of(it) }
        if (vector != null) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Icon(vector, null, tint = iconTint, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(title, style = RvType.titleS, color = tint)
            subtitle?.let { Text(it, style = RvType.bodyS, color = Rv.TextMuted) }
        }
        trailing?.let { Icon(RvIcons.of(it), null, tint = Rv.TextDim, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
internal fun MenuDivider(inset: Boolean = true) =
    RvDivider(Modifier.padding(start = if (inset) RvSpace.l + 24.dp + RvSpace.m else 0.dp))

/** A whole-row switch (Role.Switch, 48dp+), disabled until settings have loaded. */
@Composable
internal fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = RvSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(title, style = RvType.titleS, color = Rv.Text)
            Text(subtitle, style = RvType.bodyS, color = Rv.TextMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Rv.Red,
                checkedThumbColor = Rv.OnRed,
                checkedBorderColor = Rv.Red,
                uncheckedTrackColor = Rv.Surface0,
                uncheckedThumbColor = Rv.TextDim,
                uncheckedBorderColor = Rv.Border,
                disabledCheckedTrackColor = Rv.Red.copy(alpha = 0.4f),
                disabledUncheckedTrackColor = Rv.Surface0,
            ),
        )
    }
}

/**
 * Text field with a visible mono label, a [Rv.TextDim] placeholder and an optional
 * hint or error line (errors are announced through a live region).
 */
@Composable
internal fun LabeledField(
    label: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    hint: String? = null,
    error: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val stroke by animateColorAsState(
        when {
            error != null -> Rv.Red
            focused -> Rv.BorderStrong
            else -> Rv.Border
        },
        RvMotion.tween(RvMotion.FAST),
        label = "fieldStroke",
    )
    val shape = RvRadius.shapeS
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Eyebrow(label, color = Rv.TextMuted)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 52.dp else 108.dp)
                .clip(shape)
                .background(Rv.Surface0)
                .border(1.dp, stroke, shape)
                .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
            icon?.let { Icon(it, null, tint = Rv.TextDim, modifier = Modifier.size(18.dp)) }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(placeholder, style = RvType.body, color = Rv.TextDim)
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    enabled = enabled,
                    singleLine = singleLine,
                    maxLines = if (singleLine) 1 else 8,
                    textStyle = RvType.body.copy(color = Rv.Text),
                    cursorBrush = SolidColor(Rv.Red),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization, autoCorrectEnabled = !singleLine),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .semantics {
                            contentDescription = label
                            if (error != null) error(error)
                        },
                )
            }
        }
        Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            when {
                error != null -> Text(error, style = RvType.bodyS, color = Rv.RedText)
                hint != null -> Text(hint, style = RvType.bodyS, color = Rv.TextDim)
            }
        }
    }
}

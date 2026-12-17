package com.ravers.app.features.match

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvDialog
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/** Report reasons, matching `public.partner_reports.reason`. */
internal enum class ReportReason(val code: String, val label: String) {
    Fake("fake", "Fake profile or scam"),
    Harassment("harassment", "Harassment or threats"),
    Inappropriate("inappropriate", "Inappropriate photos or messages"),
    Underage("underage", "Looks under 18"),
    Spam("spam", "Spam or selling"),
    Other("other", "Something else"),
}

/**
 * Report & block: pick a reason, add optional details, send. The report goes to the RAVERS.IN
 * team for review; the person is blocked both ways and the match ends.
 */
@Composable
internal fun ReportDialog(
    name: String,
    working: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (reason: String, details: String?) -> Unit,
) {
    var reason by rememberSaveable { mutableStateOf<ReportReason?>(null) }
    var details by rememberSaveable { mutableStateOf("") }
    RvDialog(
        title = "Report $name",
        message = "Our team reviews every report. $name will be blocked and won't see you again.",
        onDismiss = { if (!working) onDismiss() },
    ) {
        Column(
            Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
        ) {
            ReportReason.entries.forEach { r ->
                val selected = r == reason
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RvRadius.shapeControl)
                        .background(if (selected) Rv.Surface2 else Rv.Surface1)
                        .border(if (selected) 1.5.dp else 1.dp, if (selected) Rv.Text else Rv.Border, RvRadius.shapeControl)
                        .selectable(selected = selected, enabled = !working, role = Role.RadioButton) { reason = r }
                        .padding(horizontal = RvSpace.m),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                ) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape)
                            .border(2.dp, if (selected) Rv.Text else Rv.ControlStroke, CircleShape)
                            .padding(5.dp)
                            .clip(CircleShape)
                            .background(if (selected) Rv.Text else Color.Transparent),
                    )
                    Text(r.label, style = RvType.body, color = Rv.Text)
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = RvSpace.xs)
                    .clip(RvRadius.shapeControl)
                    .background(Rv.Surface1)
                    .border(1.dp, Rv.Border, RvRadius.shapeControl)
                    .padding(RvSpace.m),
            ) {
                if (details.isEmpty()) Text("Add details (optional)", style = RvType.body, color = Rv.TextDim)
                BasicTextField(
                    value = details,
                    onValueChange = { details = it.take(1000) },
                    enabled = !working,
                    textStyle = RvType.body.copy(color = Rv.Text),
                    cursorBrush = SolidColor(Rv.Text),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                )
            }
        }
        RvButton(
            "Report & block",
            { reason?.let { onSubmit(it.code, details.trim().ifEmpty { null }) } },
            variant = RvButtonVariant.Destructive,
            enabled = reason != null,
            loading = working,
            loadingTitle = "Sending report…",
            disabledReason = if (reason == null && !working) "Choose a reason to send the report." else null,
        )
        RvButton("Cancel", onDismiss, variant = RvButtonVariant.Ghost, enabled = !working)
    }
}

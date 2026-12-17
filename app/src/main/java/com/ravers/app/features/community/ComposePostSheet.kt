package com.ravers.app.features.community

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.model.Topic
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * New board post: pick a topic, write up to 1,000 characters. Post stays off while the text is blank or too long.
 * [onSubmit] starts the post; it calls `done(ok)` when the server has answered, and the sheet keeps what was
 * typed if it did not work.
 */
@Composable
fun ComposePostSheet(
    partyName: String,
    initialTopic: Topic,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: (topic: Topic, body: String, done: (Boolean) -> Unit) -> Unit,
) {
    var topicWire by rememberSaveable { mutableStateOf(initialTopic.wire) }
    val topic = Topic.fromWire(topicWire)
    var text by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val length = text.trim().length
    val over = length > POST_MAX

    RvBottomSheet(onDismiss, title = "Post") {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text("Posting to $partyName", style = RvType.labelRegular, color = Rv.TextMuted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap)) {
                Topic.chips.forEach { t ->
                    SelectChip(t.label, t == topic, role = Role.RadioButton) { topicWire = t.wire }
                }
            }
            RvTextField(
                value = text,
                onValueChange = { text = it },
                label = "Your comment",
                placeholder = "Ask about the venue, pricing or meeting up",
                singleLine = false,
                minLines = 4,
                maxLines = 8,
                enabled = !busy,
                error = if (over) "That's too long. Keep it to $POST_MAX characters." else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$length/$POST_MAX",
                    style = RvType.monoCaption,
                    color = if (over) Rv.RedText else Rv.TextDim,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
            error?.let { RvInlineError(it) }
            RvButton(
                "Post",
                onClick = {
                    busy = true
                    onSubmit(topic, text) { busy = false }
                },
                enabled = length in 1..POST_MAX,
                loading = busy,
            )
        }
    }
}

/** Why are you reporting this post? One optional note up to 200 characters. */
@Composable
fun ReportSheet(onDismiss: () -> Unit, onSend: (reason: String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    val length = reason.trim().length
    val over = length > REPORT_MAX
    RvBottomSheet(onDismiss, title = "Report this post") {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                "Tell us what is wrong if you like. A few reports from different people hide a post.",
                style = RvType.labelRegular,
                color = Rv.TextMuted,
            )
            RvTextField(
                value = reason,
                onValueChange = { reason = it },
                label = "What is wrong? (optional)",
                singleLine = false,
                minLines = 3,
                maxLines = 5,
                error = if (over) "Keep it to $REPORT_MAX characters." else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Text(
                "$length/$REPORT_MAX",
                style = RvType.monoCaption,
                color = if (over) Rv.RedText else Rv.TextDim,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
            RvButton("Send report", onClick = { onSend(reason.trim()) }, enabled = !over)
        }
    }
}

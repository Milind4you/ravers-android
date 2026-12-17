package com.ravers.app.features.community

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * Start a friends group for the party, or move on to joining one with a code. Creating needs a name and a
 * photo on your profile. [onCreate] calls `done(ok)` once the server has answered.
 */
@Composable
fun FriendGroupSheet(
    partyName: String,
    ready: Boolean,
    gateMessage: String,
    error: String?,
    onOpenProfile: () -> Unit,
    onDismiss: () -> Unit,
    onCreate: (name: String, done: (Boolean) -> Unit) -> Unit,
    onHaveCode: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("$partyName crew".take(GROUP_NAME_MAX)) }
    var creating by remember { mutableStateOf(false) }
    val nameLength = name.trim().length
    val tooLong = nameLength > GROUP_NAME_MAX

    RvBottomSheet(onDismiss, title = "Going with friends?") {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                "Make a group for $partyName, or join one a friend made.",
                style = RvType.labelRegular,
                color = Rv.TextMuted,
            )
            if (!ready) {
                RvBanner(gateMessage, symbol = "person", actionTitle = "Open profile", onAction = onOpenProfile)
            }
            RvTextField(
                value = name,
                onValueChange = { name = it },
                label = "Name your group",
                placeholder = "Group name",
                helper = "Up to $GROUP_NAME_MAX characters",
                error = if (tooLong) "Keep the name to $GROUP_NAME_MAX characters." else null,
                enabled = !creating,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            RvButton(
                "Create group",
                onClick = {
                    creating = true
                    onCreate(name) { creating = false }
                },
                enabled = ready && nameLength in 1..GROUP_NAME_MAX,
                loading = creating,
            )
            RvDivider()
            RvButton("Have a code?", onClick = onHaveCode, variant = RvButtonVariant.Secondary, enabled = !creating)
            error?.let { RvInlineError(it) }
        }
    }
}

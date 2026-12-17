package com.ravers.app.features.community

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.Route
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.till.QrScanner
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.communityMessage
import kotlinx.coroutines.launch

private const val CODE_LENGTH = 6

/** Typing keeps letters and digits in capitals, six at most. A pasted invite link or longer text is cut down to its code. */
internal fun cleanCodeInput(raw: String): String {
    if (raw.length > CODE_LENGTH) parseInviteCode(raw)?.let { return it }
    return raw.uppercase().filter { it.isLetterOrDigit() }.take(CODE_LENGTH)
}

/**
 * Join a friends group. A code from a link or a scanned QR is shown with a "Join this group?" question and
 * joins only when the user taps Join. Typed codes have their own Join button, next to a QR scanner. Joining a
 * group you are already in opens it. Failures show here and never touch the shared board error.
 */
@Composable
fun JoinGroupView(code: String?) {
    val store = LocalCommunity.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val fromLink = remember(code) { code?.let(::parseInviteCode) }
    var typed by rememberSaveable { mutableStateOf(fromLink ?: "") }
    var busy by remember { mutableStateOf(false) }
    /** A code that came from a link or QR and waits for the user to say yes. */
    var confirm by rememberSaveable { mutableStateOf(fromLink) }
    var error by remember { mutableStateOf<String?>(null) }
    var scanning by rememberSaveable { mutableStateOf(false) }

    /** Joins and opens the group, replacing this screen. Shows the server's plain-words answer on failure. */
    suspend fun attempt(c: String) {
        busy = true
        error = null
        when (val r = store.join(c)) {
            is CommunityResult.Ok -> {
                nav.pop()
                nav.push(Route.FriendGroup(r.value.id))
            }
            is CommunityResult.Failed -> {
                error = r.message
                busy = false
            }
        }
    }

    LaunchedEffect(code) {
        if (code != null && fromLink == null) error = communityMessage("INVITE_INVALID")
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            RvTopBar(onBack = { nav.pop() }, title = "Join a group")
            val pending = confirm
            if (pending != null) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                ) {
                    Text(pending, style = RvType.mono, color = Rv.Text)
                    Text(
                        "Join this group? Its members will see your name and photo.",
                        style = RvType.labelRegular,
                        color = Rv.TextMuted,
                    )
                    RvButton("Join group", onClick = { scope.launch { attempt(pending) } }, loading = busy)
                    RvButton(
                        "Not now",
                        onClick = { confirm = null; typed = ""; error = null },
                        variant = RvButtonVariant.Outline,
                        enabled = !busy,
                    )
                    error?.let { RvInlineError(it) }
                }
            } else {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                ) {
                    Text(
                        "Type the 6-character code a friend sent you, or scan their QR.",
                        style = RvType.labelRegular,
                        color = Rv.TextMuted,
                    )
                    RvTextField(
                        value = typed,
                        onValueChange = { typed = cleanCodeInput(it); error = null },
                        label = "Invite code",
                        placeholder = "6 letters and numbers",
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    )
                    RvButton(
                        "Join group",
                        onClick = { parseInviteCode(typed)?.let { c -> scope.launch { attempt(c) } } },
                        enabled = parseInviteCode(typed) != null,
                        loading = busy,
                    )
                    RvButton(
                        if (scanning) "Stop scanning" else "Scan QR",
                        onClick = { scanning = !scanning; error = null },
                        variant = RvButtonVariant.Secondary,
                        enabled = !busy,
                    )
                    if (scanning) {
                        QrScanner(
                            active = scanning && !busy,
                            onCode = { raw ->
                                val c = groupInviteFromLink(raw) ?: raw.trim().takeIf { it.length == CODE_LENGTH }?.let(::parseInviteCode)
                                if (c == null) {
                                    error = "That QR code isn't a RAVERS group."
                                } else {
                                    typed = c
                                    scanning = false
                                    error = null
                                    confirm = c
                                }
                            },
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RvRadius.shapeCard),
                        )
                    }
                    error?.let { RvInlineError(it) }
                }
            }
        }
    }
}

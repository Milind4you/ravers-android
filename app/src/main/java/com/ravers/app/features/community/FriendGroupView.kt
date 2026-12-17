package com.ravers.app.features.community

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.QrImage
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvIconButton
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.model.CommunityGroup
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.match.ChatThreadSkeleton
import com.ravers.app.services.CommunityResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val GROUP_POLL_MS = 8_000L
private const val SHOWN_AVATARS = 5

/**
 * A friends group: its members, the invite (code, QR and Share) and the group chat. Messages are fetched
 * every 8 seconds while the screen is in front; the member list refreshes each time the screen resumes.
 */
@Composable
fun FriendGroupView(groupId: String) {
    val community = LocalCommunity.current
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val chat = remember(groupId) { community.chat(groupId) }
    var group by remember(groupId) { mutableStateOf<CommunityGroup?>(null) }
    var groupError by remember(groupId) { mutableStateOf<String?>(null) }
    var loaded by remember(groupId) { mutableStateOf(false) }
    var invite by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    suspend fun loadGroup() {
        when (val r = community.group(groupId)) {
            is CommunityResult.Ok -> { group = r.value; groupError = null }
            is CommunityResult.Failed -> groupError = r.message
        }
    }

    LaunchedEffect(groupId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { loadGroup() }
    }
    // Chat polling stops once the server says the group is gone or I am not a member.
    LaunchedEffect(groupId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                chat.load()
                loaded = true
                if (chat.unreachable) break
                delay(GROUP_POLL_MS)
            }
        }
    }

    val current = group
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            RvTopBar(
                onBack = { nav.pop() },
                title = current?.name ?: "Your group",
                actions = {
                    if (current != null) RvIconButton("ellipsis", "More options", onClick = { menu = true })
                },
            )
            if (current != null) {
                GroupHeader(current, onInvite = { invite = true })
            }
            (groupError ?: chat.error)?.let { message ->
                RvBanner(
                    message,
                    Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
                    symbol = "wifi.slash",
                    actionTitle = "Retry",
                    onAction = { scope.launch { loadGroup(); chat.load() } },
                )
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                if (!loaded && chat.lines.isEmpty()) {
                    ChatThreadSkeleton(Modifier.align(Alignment.BottomCenter).padding(horizontal = RvSpace.gutter))
                } else {
                    ChatThread(
                        lines = chat.lines,
                        onSend = chat::send,
                        onRetry = { chat.retry(it.id) },
                        modifier = Modifier.fillMaxSize(),
                        emptyContent = {
                            RvEmptyState("bubble.left.and.bubble.right", "Say hello", "No messages yet. Send the first one.")
                        },
                    )
                }
            }
        }
    }

    if (invite && current?.inviteCode != null) {
        InviteSheet(current, onDismiss = { invite = false })
    }
    if (menu && current != null) {
        RvBottomSheet(onDismiss = { menu = false }) {
            RvListRow("Invite friends", symbol = "qrcode", showChevron = false, onClick = { menu = false; invite = true })
            RvListRow("Leave group", symbol = "trash", destructive = true, showChevron = false, onClick = { menu = false; confirmLeave = true })
        }
    }
    if (confirmLeave && current != null) {
        val alone = current.members.size <= 1
        RvConfirmDialog(
            title = "Leave this group?",
            message = when {
                alone -> "You are the only one in it, so leaving deletes the group."
                current.isOwner -> "The group stays for everyone else. The person who joined first becomes the owner."
                else -> "You will stop seeing its chat. You can come back with the invite code."
            },
            confirmTitle = "Leave",
            loading = leaving,
            onDismiss = { if (!leaving) confirmLeave = false },
            onConfirm = {
                leaving = true
                scope.launch {
                    val problem = community.leaveGroup(groupId)
                    leaving = false
                    if (problem == null) {
                        confirmLeave = false
                        nav.pop()
                    } else {
                        confirmLeave = false
                        toaster?.show(problem, RvToastKind.Error)
                    }
                }
            },
        )
    }
}

@Composable
private fun GroupHeader(group: CommunityGroup, onInvite: () -> Unit) {
    val count = group.members.size
    Row(
        Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy((-8).dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics { contentDescription = "$count members" },
            ) {
                group.members.take(SHOWN_AVATARS).forEach { PersonAvatar(it.name, it.avatarPath, size = 32.dp) }
                if (count > SHOWN_AVATARS) {
                    Chip("+${count - SHOWN_AVATARS}", Modifier.padding(start = RvSpace.m))
                }
            }
            Text(
                "${if (count == 1) "1 member" else "$count members"} of ${group.maxMembers}",
                style = RvType.caption,
                color = Rv.TextMuted,
            )
        }
        if (group.inviteCode != null) {
            // Outline: the chat's send button is this screen's one red action.
            RvButton("Invite", onClick = onInvite, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, leadingSymbol = "qrcode")
        }
    }
}

@Composable
private fun InviteSheet(group: CommunityGroup, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val code = group.inviteCode ?: return
    val party = group.partyName ?: group.name
    RvBottomSheet(onDismiss, title = "Invite friends") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                code,
                style = RvType.displayM,
                color = Rv.Text,
                modifier = Modifier.semantics { contentDescription = "Invite code ${code.toList().joinToString(" ")}" },
            )
            QrImage(groupInviteLink(code), size = 200.dp, contentDescription = "QR code for the invite link")
            Text(
                if (group.partyId != null) "Works until the party ends" else "Anyone with the code can join",
                style = RvType.labelRegular,
                color = Rv.TextMuted,
            )
            RvButton(
                "Share",
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, groupShareText(party, code))
                    }
                    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                },
            )
            RvButton(
                "Copy code",
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("RAVERS invite code", code))
                    toaster?.show("Code copied.")
                },
                variant = RvButtonVariant.Secondary,
            )
        }
    }
}

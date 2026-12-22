package com.ravers.app.features.partner.nearby

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvSwitch
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.community.offline.BluetoothAccess
import com.ravers.app.features.community.offline.OfflineChatControl
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.match.RaverPortrait
import kotlinx.coroutines.launch

/** "Nearby now" under the swipe deck, the same as on the iPhone: the switch, and everyone close by with Like or Chat. */
@Composable
fun NearbyPartnerSection(nearby: NearbyPartnerService, store: MatchStore, onChat: (RaverProfile) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refused = !BluetoothAccess.granted(context) }
    val turnOn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    fun allow() = ask.launch(BluetoothAccess.permissions)

    NearbyPartnerCard(
        visible = nearby.isVisible,
        online = nearby.isOnline,
        access = nearby.access,
        problem = nearby.problem,
        ravers = nearby.ravers,
        action = {
            when {
                store.isMatched(it.profile) -> NearbyAction.Chat
                it.id in nearby.ledger.likesSent -> NearbyAction.Liked
                else -> NearbyAction.Like
            }
        },
        onVisible = { on ->
            nearby.showMe(on)
            if (on && !BluetoothAccess.granted(context)) allow()
        },
        accessButton = if (nearby.access == NearbyAccess.Off) "Turn on" else if (refused) "Settings" else "Allow",
        onAccess = {
            when {
                nearby.access == NearbyAccess.Off -> runCatching { turnOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                // Android stops asking after two refusals.
                refused -> OfflineChatControl.get(context).openAppSettings(context)
                else -> allow()
            }
        },
        onLike = { scope.launch { store.likeNearby(it.profile) } },
        onChat = { onChat(store.match(it.profile)?.raver ?: it.profile) },
        modifier = modifier,
    )
}

internal enum class NearbyAction { Like, Liked, Chat }

/** The line under "Nearby now". */
internal fun nearbyStatus(visible: Boolean, access: NearbyAccess, close: Int): String = when {
    !visible -> "Turn on to find ravers at the same party, even with no internet. Uses Bluetooth."
    access != NearbyAccess.Ready -> "Other ravers can't see you yet."
    close == 0 -> "You're visible to ravers close by."
    close == 1 -> "1 raver close to you."
    else -> "$close ravers close to you."
}

@Composable
internal fun NearbyPartnerCard(
    visible: Boolean,
    online: Boolean,
    access: NearbyAccess,
    problem: String?,
    ravers: List<NearbyRaver>,
    action: (NearbyRaver) -> NearbyAction,
    onVisible: (Boolean) -> Unit,
    accessButton: String,
    onAccess: () -> Unit,
    onLike: (NearbyRaver) -> Unit,
    onChat: (NearbyRaver) -> Unit,
    modifier: Modifier = Modifier,
) {
    RvCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = RvSpace.l)) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Row(Modifier.padding(horizontal = RvSpace.l), horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    RvEyebrow("Nearby now")
                    Text(nearbyStatus(visible, access, ravers.count { it.connected }), style = RvType.labelRegular, color = Rv.TextMuted)
                }
                RvSwitch(visible, onVisible, contentDescription = "Visible to ravers nearby")
            }
            if (!visible) return@Column
            if (access != NearbyAccess.Ready) {
                Row(
                    Modifier.padding(horizontal = RvSpace.l), horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (access == NearbyAccess.Off) "Turn on Bluetooth to find ravers nearby." else "Allow Bluetooth to find ravers nearby.",
                        style = RvType.labelRegular, color = Rv.Text, modifier = Modifier.weight(1f),
                    )
                    RvButton(accessButton, onAccess, size = RvButtonSize.Small, variant = RvButtonVariant.Secondary)
                }
                return@Column
            }
            LinkDot(
                if (online) "Online · nearby uses Bluetooth too" else "No internet · working over Bluetooth",
                if (online) Rv.Success else Rv.Warning,
                Modifier.padding(horizontal = RvSpace.l),
            )
            when {
                problem != null -> Text(problem, style = RvType.labelRegular, color = Rv.RedText, modifier = Modifier.padding(horizontal = RvSpace.l))
                ravers.isEmpty() -> Row(
                    Modifier.padding(horizontal = RvSpace.l), horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RvIcons.Offline, null, tint = Rv.RedText, modifier = Modifier.size(20.dp))
                    Text("Looking for ravers close by…", style = RvType.labelRegular, color = Rv.TextMuted)
                }
                else -> LazyRow(contentPadding = PaddingValues(horizontal = RvSpace.l), horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    items(ravers, key = { it.id }) { RaverCard(it, action(it), onLike, onChat) }
                }
            }
        }
    }
}

@Composable
private fun RaverCard(raver: NearbyRaver, action: NearbyAction, onLike: (NearbyRaver) -> Unit, onChat: (NearbyRaver) -> Unit) {
    val profile = raver.profile
    Column(Modifier.width(140.dp), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        Box {
            RaverPortrait(profile, Modifier.fillMaxWidth().height(150.dp).clip(RvRadius.shapeControl))
            LinkDot(
                if (raver.connected) "Here" else "Away", if (raver.connected) Rv.Success else Rv.TextDim,
                Modifier.padding(RvSpace.s).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = RvSpace.s, vertical = RvSpace.xxs),
            )
        }
        Text(profile.name, style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(
            Modifier.semantics(mergeDescendants = true) {
                contentDescription = if (raver.verified) "Account verified" else "Account not verified yet. It's checked when you're online."
            },
            horizontalArrangement = Arrangement.spacedBy(RvSpace.xs), verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = if (raver.verified) Rv.Success else Rv.TextDim
            Icon(RvIcons.of(if (raver.verified) "checkmark.seal.fill" else "questionmark.circle"), null, tint = ink, modifier = Modifier.size(14.dp))
            Text(if (raver.verified) "Verified" else "Not verified yet", style = RvType.caption, color = ink, maxLines = 1)
        }
        Text(
            profile.genres.take(2).joinToString(" · ").ifEmpty { profile.city ?: "Raver" },
            style = RvType.caption, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val wide = Modifier.fillMaxWidth().padding(top = RvSpace.xs)
        when (action) {
            NearbyAction.Chat -> RvButton("Chat", { onChat(raver) }, wide, size = RvButtonSize.Small)
            NearbyAction.Liked -> RvButton("Liked", {}, wide, size = RvButtonSize.Small, variant = RvButtonVariant.Secondary, enabled = false)
            NearbyAction.Like -> RvButton("Like", { onLike(raver) }, wide, size = RvButtonSize.Small, enabled = raver.connected)
        }
    }
}

/** The chat header's line about how messages travel right now. */
@Composable
fun ChatLinkBadge(link: ChatLink, modifier: Modifier = Modifier) = LinkDot(
    link.label,
    when (link) {
        ChatLink.Online, ChatLink.Both -> Rv.Success
        ChatLink.Nearby -> Rv.Warning
        ChatLink.Offline -> Rv.TextDim
    },
    modifier,
)

@Composable
private fun LinkDot(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(text, style = RvType.caption, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

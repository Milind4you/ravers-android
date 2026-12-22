package com.ravers.app.features.community

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.GroupSticker
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.community.offline.GroupLocator
import com.ravers.app.features.community.offline.GroupPhoto
import com.ravers.app.features.community.offline.OfflineGroupRepository
import com.ravers.app.features.community.offline.OfflineItem
import com.ravers.app.features.community.offline.VoicePlayer
import com.ravers.app.features.community.offline.SharedPhoto
import com.ravers.app.features.community.offline.VoiceRecorder
import com.ravers.app.features.match.ChatItem
import com.ravers.app.features.match.ChatLine
import com.ravers.app.features.match.SendState
import com.ravers.app.features.match.lineStatus
import com.ravers.app.features.profile.loadDownsampledPhoto
import com.ravers.mesh.OfflineGroupProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/** Words shared with the iPhone app (SquadChatView.swift). Change both together. */
internal object GroupItemCopy {
    const val ATTACH = "Add photo, voice note, sticker or location"
    const val HIDE = "Hide attachments"
    const val PHOTO_UNREADABLE = "Couldn't open that photo."
    const val PHOTO_NOT_SHARED = "Couldn't share that photo."
    const val PHOTO_TOO_BIG = "That photo couldn't be prepared."
    const val MIC = "Allow the microphone for RAVERS in Settings to send voice notes."
    const val MIC_BUSY = "Couldn't record. Another app may be using the microphone."
    const val VOICE_SHORT = "That voice note was too short."
    const val VOICE_BROKEN = "Couldn't play that voice note."
    const val PHOTO_WAITING = "Photo loads with signal"
    const val VOICE_WAITING = "Voice note loads with signal"
    const val SHARE_TITLE = "Share your location?"
    const val SHARE_BODY = "Everyone in this group will see where you are now. It's a one-time pin. Your phone doesn't keep sharing it."
}

/** A map pin: the location arrow is the same shape as Send. */
internal const val LOCATION_SYMBOL = "mappin"

/** Under a pin's title: how close it is, when the phone knew. Same words as iPhone. */
internal fun pinNote(text: String): String = text.ifEmpty { "Tap to see on the map" }

/** "0:07" */
internal fun clockText(ms: Int): String = String.format(Locale.US, "%d:%02d", ms / 60_000, ms / 1000 % 60)

/** The attach menu, the recorder and the player of one group chat. */
internal class GroupAttach(
    private val context: Context,
    private val scope: CoroutineScope,
    val groupId: String,
    private val offline: OfflineGroupRepository,
) {
    var online by mutableStateOf(true)
    var menu by mutableStateOf(false)
    var stickers by mutableStateOf(false)
    var askLocation by mutableStateOf(false)
    var locating by mutableStateOf(false)
    var recording by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
    val player = VoicePlayer(context)
    private val recorder = VoiceRecorder(context)
    private var recorded: OfflineItem.Voice? = null

    val recordedMs: Int get() = recorded?.durationMs ?: recorder.elapsedMs.coerceAtMost(VoiceRecorder.MAX_MS)

    var pickPhoto: () -> Unit = {}
    var startVoice: () -> Unit = {}
    var startLocation: () -> Unit = {}

    fun send(item: OfflineItem, failed: String = "That message couldn't be sent.") {
        scope.launch { if (!offline.sendItem(groupId, item)) problem = failed }
    }

    fun photo(uri: Uri) {
        scope.launch {
            val data = loadDownsampledPhoto(context, uri)
            if (data == null) { problem = GroupItemCopy.PHOTO_UNREADABLE; return@launch }
            val limit = if (online) GroupPhoto.MAX_BYTES else OfflineGroupProtocol.MAX_MEDIA_BYTES
            val small = withContext(Dispatchers.Default) { GroupPhoto.fit(data, limit) }
            if (small == null) problem = GroupItemCopy.PHOTO_TOO_BIG else send(OfflineItem.Photo(small), GroupItemCopy.PHOTO_TOO_BIG)
        }
    }

    fun record() {
        player.stop()
        recorded = null
        recording = recorder.start()
        if (!recording) problem = GroupItemCopy.MIC_BUSY
    }

    /** The minute is up, a call came in, or the app left the screen: what was said is kept until Send or Cancel. */
    fun holdRecording() { if (recording && recorded == null) recorded = recorder.finish() }

    /** Called while the recorder is open. */
    fun checkRecording() {
        if (!recording || recorded != null) return
        val interrupted = recorder.interrupted
        if (interrupted || recordedMs >= VoiceRecorder.MAX_MS) holdRecording()
        // Stopped before anything was said, for example when a call is already going on.
        if (interrupted && recorded == null) { recording = false; problem = GroupItemCopy.MIC_BUSY }
    }

    fun sendRecording() {
        holdRecording()
        recording = false
        recorded?.let { send(it) } ?: run { problem = GroupItemCopy.VOICE_SHORT }
        recorded = null
    }

    fun cancelRecording() {
        recorder.cancel()
        recorded = null
        recording = false
    }

    fun shareLocation() {
        locating = true
        scope.launch {
            val fix = GroupLocator.fix(context)
            locating = false
            if (fix == null) { problem = GroupLocator.UNAVAILABLE; return@launch }
            send(OfflineItem.Location(fix.latitude, fix.longitude, if (fix.hasAccuracy()) "within ${fix.accuracy.roundToInt()} m" else ""))
        }
    }

    suspend fun file(line: ChatLine): ByteArray? = offline.file(groupId, line.id.lowercase(), line.item is ChatItem.Voice)

    fun share(line: ChatLine) {
        scope.launch {
            val data = file(line)
            if (data == null || !SharedPhoto.share(context, line.id.lowercase(), data)) problem = GroupItemCopy.PHOTO_NOT_SHARED
        }
    }

    fun toggle(line: ChatLine) {
        if (player.playing == line.id) { player.stop(); return }
        scope.launch {
            val data = file(line)
            if (data == null) problem = GroupItemCopy.VOICE_WAITING
            else if (!player.play(line.id, data)) problem = GroupItemCopy.VOICE_BROKEN
        }
    }

    fun close() { cancelRecording(); player.stop() }
}

/** The attach state of a chat with its permission questions, sticker sheet and location dialog. */
@Composable
internal fun rememberGroupAttach(groupId: String, online: Boolean): GroupAttach {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val a = remember(groupId) { GroupAttach(context, scope, groupId, OfflineGroupRepository.get(context)) }
    a.online = online
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) a.photo(uri) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) a.record() else a.problem = GroupItemCopy.MIC }
    val place = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (GroupLocator.allowed(context)) a.shareLocation() else a.problem = GroupLocator.DENIED
    }
    a.pickPhoto = { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    a.startVoice = {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (ok) a.record() else mic.launch(Manifest.permission.RECORD_AUDIO)
    }
    a.startLocation = { if (GroupLocator.allowed(context)) a.shareLocation() else place.launch(GroupLocator.permissions) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { a.holdRecording(); a.player.stop() }
    DisposableEffect(a) { onDispose { a.close() } }

    if (a.stickers) StickerSheet(onDismiss = { a.stickers = false }) { a.stickers = false; a.send(OfflineItem.Sticker(it)) }
    if (a.askLocation) {
        RvConfirmDialog(
            title = GroupItemCopy.SHARE_TITLE,
            message = GroupItemCopy.SHARE_BODY,
            confirmTitle = "Share",
            destructive = false,
            onDismiss = { a.askLocation = false },
            onConfirm = { a.askLocation = false; a.startLocation() },
        )
    }
    return a
}

// ───────────────────────── Composer ─────────────────────────

@Composable
internal fun AttachButton(a: GroupAttach) {
    Box(
        Modifier
            .size(RvSpace.touch)
            .clip(CircleShape)
            .background(Rv.Surface2)
            .semantics { contentDescription = if (a.menu) GroupItemCopy.HIDE else GroupItemCopy.ATTACH }
            .pressable(pressedScale = 0.94f, focusShape = CircleShape) { a.menu = !a.menu },
        contentAlignment = Alignment.Center,
    ) {
        Icon(RvIcons.of("plus"), null, tint = Rv.Text, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (a.menu) 45f else 0f })
    }
}

@Composable
internal fun AttachMenu(a: GroupAttach) {
    val photo = "Photo"
    val voice = "Voice"
    val sticker = "Sticker"
    val location = if (a.locating) "Finding you…" else "Location"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = fittedStyle(listOf(photo, voice, sticker, location), RvType.captionStrong, (maxWidth - RvSpace.s * 3) / 4 - RvSpace.xs * 2)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            val m = Modifier.weight(1f).fillMaxHeight()
            AttachTile(photo, "photo.on.rectangle", style, m) { a.menu = false; a.pickPhoto() }
            AttachTile(voice, "mic.fill", style, m) { a.menu = false; a.startVoice() }
            AttachTile(sticker, "face.smiling", style, m) { a.menu = false; a.stickers = true }
            AttachTile(location, LOCATION_SYMBOL, style, m, enabled = !a.locating) { a.menu = false; a.askLocation = true }
        }
    }
}

/** [style], smaller only when a word of [labels] would not fit in [width] (the largest text sizes). */
@Composable
private fun fittedStyle(labels: List<String>, style: TextStyle, width: Dp): TextStyle {
    val measurer = rememberTextMeasurer()
    // A pixel spare for rounding.
    val room = with(LocalDensity.current) { width.toPx().toInt() - 1 }
    return remember(measurer, room, labels, style) { wholeWords(measurer, labels, style, room) }
}

@Composable
private fun AttachTile(title: String, symbol: String, style: TextStyle, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier
            .heightIn(min = 60.dp)
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface2)
            .pressable(enabled = enabled, focusShape = RvRadius.shapeControl, onClick = onClick)
            .padding(horizontal = RvSpace.xs, vertical = RvSpace.s),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs, Alignment.CenterVertically),
    ) {
        Icon(RvIcons.of(symbol), null, tint = if (enabled) Rv.Text else Rv.TextDim, modifier = Modifier.size(20.dp))
        Text(title, style = style, color = if (enabled) Rv.Text else Rv.TextDim, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** While a voice note is being recorded: Cancel, the time so far and Send. */
@Composable
internal fun RecorderBar(a: GroupAttach) {
    var ms by remember { mutableIntStateOf(0) }
    LaunchedEffect(a) {
        while (true) {
            a.checkRecording()
            ms = a.recordedMs
            delay(200)
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = RvSpace.touch), horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
        TextAction("Cancel", a::cancelRecording)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Rv.Red))
            Text("${clockText(ms)} of ${clockText(VoiceRecorder.MAX_MS)}", style = RvType.body, color = Rv.Text)
        }
        Box(
            Modifier
                .size(RvSpace.touch)
                .clip(CircleShape)
                .background(Rv.ButtonRed)
                .semantics { contentDescription = "Send voice note" }
                .pressable(pressedScale = 0.94f, focusShape = CircleShape, onClick = a::sendRecording),
            contentAlignment = Alignment.Center,
        ) { Icon(RvIcons.of("paperplane.fill"), null, tint = Rv.OnRed, modifier = Modifier.size(20.dp)) }
    }
}

@Composable
private fun StickerSheet(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val captions = remember { GroupSticker.all.map { it.caption } }
    RvBottomSheet(onDismiss = onDismiss, title = "Stickers") {
        BoxWithConstraints {
            val caption = fittedStyle(captions, RvType.monoS, (maxWidth - RvSpace.m * 3) / 4 - RvSpace.xs * 2)
            LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.heightIn(max = 440.dp),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                verticalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                items(GroupSticker.all, key = { it.id }) { s ->
                    Column(
                        Modifier
                            .heightIn(min = 84.dp)
                            .clip(RvRadius.shapeControl)
                            .background(Rv.Surface2)
                            .semantics(mergeDescendants = true) { contentDescription = s.spoken }
                            .pressable(focusShape = RvRadius.shapeControl) { onPick(s.id) }
                            .padding(RvSpace.xs),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(RvSpace.xs, Alignment.CenterVertically),
                    ) {
                        Text(s.emoji, fontSize = 36.sp)
                        Text(s.caption, style = caption, color = Rv.TextMuted, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
            }
        }
    }
}

// ───────────────────────── Bubbles ─────────────────────────

/** A photo, voice note, sticker or pin in a group chat. Text uses SocialMessageBubble. */
@Composable
internal fun GroupItemBubble(line: ChatLine, attach: GroupAttach, showSender: Boolean, onRetry: () -> Unit) {
    val mine = line.isMine
    val failed = line.state == SendState.Failed
    val retry = failed || (!mine && line.transfer?.stalled == true)
    val sending = line.state == SendState.Sending
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.graphicsLayer { alpha = if (sending) 0.72f else 1f },
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
        ) {
            if (showSender && !mine) Text(line.sender, style = RvType.captionStrong, color = Rv.TextMuted, maxLines = 1)
            when (val item = line.item) {
                ChatItem.Photo -> PhotoBubble(line, attach)
                is ChatItem.Voice -> VoiceBubble(line, item, attach)
                is ChatItem.Sticker -> StickerBubble(item)
                is ChatItem.Location -> LocationBubble(line, item)
                null -> Unit
            }
            Text(
                lineStatus(line),
                style = RvType.monoS,
                color = if (failed) Rv.RedText else Rv.TextDim,
                modifier = if (retry) Modifier.heightIn(min = 32.dp).pressable(onClickLabel = "Retry", onClick = onRetry) else Modifier,
            )
        }
    }
}

@Composable
private fun PhotoBubble(line: ChatLine, attach: GroupAttach) {
    var image by remember(line.id) { mutableStateOf<ImageBitmap?>(null) }
    var tried by remember(line.id) { mutableStateOf(false) }
    var open by remember(line.id) { mutableStateOf(false) }
    LaunchedEffect(line.id, attach.online, line.transfer == null) {
        if (image != null) return@LaunchedEffect
        val data = attach.file(line)
        image = data?.let { d -> withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(d, 0, d.size)?.asImageBitmap() } }
        tried = true
    }
    Box(
        Modifier
            .size(230.dp, 172.dp)
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface2)
            .semantics { contentDescription = "Photo" }
            .pressable(enabled = image != null, onClickLabel = "Open photo", pressedScale = 0.98f, focusShape = RvRadius.shapeControl) { open = true },
        contentAlignment = Alignment.Center,
    ) {
        val shown = image
        if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Icon(RvIcons.of("photo"), null, tint = Rv.TextDim, modifier = Modifier.size(24.dp))
            if (tried && line.transfer == null) Text(GroupItemCopy.PHOTO_WAITING, style = RvType.caption, color = Rv.TextDim)
        }
        line.transfer?.takeIf { shown == null || line.isMine }?.let { TransferBar(it.percent, Modifier.align(Alignment.BottomCenter)) }
    }
    if (line.text.isNotEmpty()) Text(line.text, style = RvType.body, color = Rv.Text)
    val shown = image
    if (open && shown != null) PhotoViewer(shown, onShare = { attach.share(line) }) { open = false }
}

@Composable
private fun TransferBar(percent: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).background(Rv.Surface)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(percent / 100f).background(Rv.Text))
    }
}

@Composable
private fun PhotoViewer(image: ImageBitmap, onShare: () -> Unit, onClose: () -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            Image(
                image, "Photo",
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTransformGestures { _, _, by, _ -> zoom = (zoom * by).coerceIn(1f, 4f) } }
                    .graphicsLayer { scaleX = zoom; scaleY = zoom },
                contentScale = ContentScale.Fit,
            )
            Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(RvSpace.s)) {
                RvIconButton("square.and.arrow.up", "Share photo", onClick = onShare)
                RvIconButton("xmark", "Close", onClick = onClose)
            }
        }
    }
}

@Composable
private fun VoiceBubble(line: ChatLine, item: ChatItem.Voice, attach: GroupAttach) {
    val playing = attach.player.playing == line.id
    var progress by remember(line.id) { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        progress = 0f
        while (playing) { progress = attach.player.progress; delay(100) }
    }
    Column(Modifier.width(230.dp).clip(RvRadius.shapeControl).background(if (line.isMine) Rv.Surface2 else Rv.Surface)) {
        Row(Modifier.padding(RvSpace.s), horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(RvSpace.touch)
                    .clip(CircleShape)
                    .background(Rv.Text)
                    .semantics { contentDescription = if (playing) "Stop voice note" else "Play voice note, ${item.durationMs / 1000} seconds" }
                    .pressable(pressedScale = 0.94f, focusShape = CircleShape) { attach.toggle(line) },
                contentAlignment = Alignment.Center,
            ) { Icon(RvIcons.of(if (playing) "pause.fill" else "play.fill"), null, tint = Rv.Background, modifier = Modifier.size(20.dp)) }
            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Rv.Border)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(Rv.Text))
            }
            Text(clockText(item.durationMs), style = RvType.monoS, color = Rv.TextMuted, modifier = Modifier.padding(end = RvSpace.xs))
        }
        line.transfer?.let { TransferBar(it.percent) }
    }
}

@Composable
private fun StickerBubble(item: ChatItem.Sticker) {
    val s = GroupSticker.find(item.id)
    Column(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Sticker, ${s?.spoken ?: "new in a later version"}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.xxs),
    ) {
        Text(s?.emoji ?: "✨", fontSize = 64.sp)
        Text(
            s?.caption ?: "Sticker",
            style = RvType.captionStrong,
            color = Rv.Text,
            modifier = Modifier.clip(CircleShape).background(Rv.Surface2).padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun LocationBubble(line: ChatLine, item: ChatItem.Location) {
    val context = LocalContext.current
    val title = if (line.isMine) "My location" else "${line.sender}'s location"
    Row(
        Modifier
            .width(230.dp)
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Border, RvRadius.shapeControl)
            .pressable(onClickLabel = "Open in Maps", pressedScale = 0.98f, focusShape = RvRadius.shapeControl) {
                val at = String.format(Locale.US, "%.6f,%.6f", item.lat, item.lng)
                val app = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=$at(${Uri.encode(title)})"))
                val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$at"))
                runCatching { context.startActivity(app) }.onFailure { runCatching { context.startActivity(web) } }
            }
            .padding(RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.of(LOCATION_SYMBOL), null, tint = Rv.Red, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = RvType.captionStrong, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(pinNote(line.text), style = RvType.caption, color = Rv.TextMuted)
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextDim, modifier = Modifier.size(16.dp))
    }
}

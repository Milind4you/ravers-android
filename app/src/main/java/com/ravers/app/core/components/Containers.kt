package com.ravers.app.core.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.window.DialogProperties
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild

/** Hosts full-screen covers above the whole app (tab bar included), inside the activity window. */
class OverlayHostState {
    internal val entries = mutableStateListOf<OverlayEntry>()
}

internal class OverlayEntry {
    var content: @Composable () -> Unit by mutableStateOf({})
}

val LocalOverlayHost = staticCompositionLocalOf<OverlayHostState?> { null }

/** Wrap the app root in this so [FullScreenCover]s render edge to edge in the activity window. */
@Composable
fun OverlayHost(content: @Composable () -> Unit) {
    val state = remember { OverlayHostState() }
    CompositionLocalProvider(LocalOverlayHost provides state) {
        Box(Modifier.fillMaxSize()) {
            content()
            state.entries.forEach { entry -> key(entry) { entry.content() } }
        }
    }
}

/**
 * SwiftUI `.fullScreenCover(isPresented:)`, sliding up from the bottom.
 * Rendered in the app's [OverlayHost] rather than a separate dialog window: dialog
 * windows don't receive reliable system-bar insets, which pushed bottom-pinned
 * buttons (checkout's CTA) under the gesture bar on real phones. The caller's
 * composition locals (navigator, session, saved state) are carried over.
 */
@Composable
fun FullScreenCover(isPresented: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    if (!isPresented) return
    val host = LocalOverlayHost.current
    val latestContent by rememberUpdatedState(content)
    val latestDismiss by rememberUpdatedState(onDismiss)
    if (host == null) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { CoverSurface { latestContent() } }
        return
    }
    val locals = currentCompositionLocalContext
    val entry = remember { OverlayEntry() }
    SideEffect {
        entry.content = {
            CompositionLocalProvider(locals) {
                BackHandler { latestDismiss() }
                CoverSurface { latestContent() }
            }
        }
    }
    DisposableEffect(host, entry) {
        host.entries.add(entry)
        onDispose { host.entries.remove(entry) }
    }
}

@Composable
private fun CoverSurface(content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        state,
        enter = slideInVertically(RvMotion.tween(RvMotion.SLOW, RvMotion.EmphasizedDecelerate)) { it / 6 } + fadeIn(RvMotion.tween()),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Rv.Background)
                // Swallow touches so nothing underneath the cover reacts.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
        ) { content() }
    }
}

/** Branded dialog shell used by [RvAlert] and [RvConfirmDialog]. */
@Composable
internal fun RvDialog(title: String, message: String?, onDismiss: () -> Unit, buttons: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        val state = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(state, enter = scaleIn(RvMotion.spring(stiffness = Spring.StiffnessMedium), initialScale = 0.92f) + fadeIn(RvMotion.tween(RvMotion.FAST))) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RvRadius.shapeL)
                    .background(Rv.Surface)
                    .border(1.dp, Rv.Border, RvRadius.shapeL)
                    .semantics { paneTitle = title }
                    .padding(RvSpace.xl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                Text(title.uppercase(), style = RvType.displayS, color = Rv.Text)
                message?.let { Text(it, style = RvType.body, color = Rv.TextMuted) }
                Column(Modifier.padding(top = RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s), content = buttons)
            }
        }
    }
}

/** SwiftUI `.alert(title, isPresented:) { OK } message:`. Hidden while [message] is null. */
@Composable
fun RvAlert(title: String, message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    RvDialog(title, message, onDismiss) {
        RvButton("OK", onDismiss, variant = RvButtonVariant.Secondary, height = 48.dp)
    }
}

/** Confirmation for destructive or irreversible actions (sign out, unmatch, delete). */
@Composable
fun RvConfirmDialog(
    title: String,
    message: String?,
    confirmTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = true,
    dismissTitle: String = "Cancel",
    loading: Boolean = false,
) {
    RvDialog(title, message, onDismiss) {
        RvButton(
            confirmTitle,
            onConfirm,
            variant = if (destructive) RvButtonVariant.Destructive else RvButtonVariant.Primary,
            height = 48.dp,
            loading = loading,
        )
        RvButton(dismissTitle, onDismiss, variant = RvButtonVariant.Ghost, height = 48.dp, enabled = !loading)
    }
}

/** A toast that springs in from the top, like the iOS overlay toasts. */
@Composable
fun TopToast(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(RvMotion.spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)) { -it * 2 } + fadeIn(RvMotion.tween(RvMotion.FAST)),
        exit = slideOutVertically(RvMotion.tween(RvMotion.BASE, RvMotion.EmphasizedAccelerate)) { -it * 2 } + fadeOut(RvMotion.tween(RvMotion.FAST)),
    ) { content() }
}

/** Standard toast pill content: icon, message and an optional action ("VIEW"). */
@Composable
fun RvToast(
    message: String,
    modifier: Modifier = Modifier,
    symbol: String = "checkmark.circle.fill",
    actionTitle: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier
            .padding(horizontal = RvSpace.gutter)
            .fillMaxWidth()
            .clip(RvRadius.shapeM)
            .background(Rv.Surface2)
            .border(1.dp, Rv.Border, RvRadius.shapeM)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(start = RvSpace.l, end = RvSpace.xs, top = RvSpace.xs, bottom = RvSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Rv.RedTint), contentAlignment = Alignment.Center) {
            Icon(RvIcons.of(symbol), null, tint = Rv.Red, modifier = Modifier.size(16.dp))
        }
        Text(message, style = RvType.titleS, color = Rv.Text, modifier = Modifier.weight(1f).padding(vertical = RvSpace.m))
        if (actionTitle != null && onAction != null) TextAction(actionTitle.uppercase(), onAction, modifier = Modifier.padding(end = RvSpace.s))
    }
}

/** Themed modal bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RvBottomSheet(onDismiss: () -> Unit, skipPartiallyExpanded: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded),
        containerColor = Rv.Surface,
        contentColor = Rv.Text,
        scrimColor = Rv.Scrim,
        shape = RoundedTop,
        dragHandle = { Box(Modifier.padding(top = RvSpace.m, bottom = RvSpace.s).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Rv.BorderStrong)) },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s), content = content)
    }
}

private val RoundedTop = androidx.compose.foundation.shape.RoundedCornerShape(topStart = RvRadius.l, topEnd = RvRadius.l)

// ───────────────────────── Frosted glass ─────────────────────────

/** One per screen: `val haze = rememberRvHaze()`, then `Modifier.rvHazeSource(haze)` on the scrolling content. */
@Composable
fun rememberRvHaze(): HazeState = remember { HazeState() }

/** Marks the content that frosted bars on this screen blur. */
fun Modifier.rvHazeSource(state: HazeState?): Modifier = if (state == null) this else haze(state)

private val GlassStyle = HazeStyle(
    backgroundColor = Rv.Background,
    tint = HazeTint(Rv.Background.copy(alpha = 0.55f)),
    blurRadius = 24.dp,
    noiseFactor = 0.08f,
    fallbackTint = HazeTint(Rv.Glass),
)

/**
 * The `.ultraThinMaterial` bottom bar: real blur on Android 12+, a dense tint below.
 * Draws a hairline on its top edge. Callers add their own padding.
 */
@Composable
fun RvFrostedBar(hazeState: HazeState?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .then(if (hazeState != null) Modifier.hazeChild(hazeState, GlassStyle) else Modifier.background(Rv.Glass))
            .drawBehind { drawLine(Rv.Border, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) },
        content = content,
    )
}

/** Translucent scrim colour for overlays drawn above content. */
val ScrimColor: Color get() = Rv.Scrim

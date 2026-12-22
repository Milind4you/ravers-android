package com.ravers.app.core.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.sp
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
import dev.chrisbanes.haze.haze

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
        enter = slideInVertically(RvMotion.tween(RvMotion.STATE)) { it / 6 } + fadeIn(RvMotion.tween(RvMotion.MICRO)),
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

/**
 * Dialog (2a): Surface 2, radius 24, 9% ring, 24 padding, Title 18/600 (sentence case), body Label
 * Muted at 1.5 line height. [buttons] is a free content column (forms, choices) under the message;
 * [actions] is the right-aligned action row: safe text button first (left), the consequence button
 * (destructive outline) on the right. State the consequence in money and time.
 */
@Composable
fun RvDialog(
    title: String,
    message: String?,
    onDismiss: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)? = null,
    buttons: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss) {
        val state = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(state, enter = scaleIn(RvMotion.tween(RvMotion.STATE), initialScale = 0.96f) + fadeIn(RvMotion.tween(RvMotion.MICRO))) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RvRadius.shapeDialog)
                    .background(Rv.Surface)
                    .border(1.dp, Rv.Hairline9, RvRadius.shapeDialog)
                    .semantics { paneTitle = title }
                    .padding(RvSpace.xl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                Text(title, style = RvType.title, color = Rv.Text, modifier = Modifier.semantics { heading() })
                message?.let { Text(it, style = RvType.labelRegular.copy(lineHeight = 21.sp), color = Rv.TextMuted) }
                Column(Modifier.padding(top = RvSpace.xs), verticalArrangement = Arrangement.spacedBy(RvSpace.s), content = buttons)
                if (actions != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = RvSpace.s),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            }
        }
    }
}

/** SwiftUI `.alert(title, isPresented:) { OK } message:`. Hidden while [message] is null. */
@Composable
fun RvAlert(title: String, message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    RvDialog(title, message, onDismiss, actions = {
        RvButton("OK", onDismiss, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false)
    })
}

/**
 * Confirmation for destructive or irreversible actions (sign out, unmatch, delete): safe action
 * ([dismissTitle], ghost) on the left, consequence ([confirmTitle], destructive outline, or
 * primary when not [destructive]) on the right.
 */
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
    RvDialog(title, message, onDismiss, actions = {
        RvButton(dismissTitle, onDismiss, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, enabled = !loading, fillWidth = false)
        RvButton(
            confirmTitle,
            onConfirm,
            variant = if (destructive) RvButtonVariant.Destructive else RvButtonVariant.Primary,
            size = RvButtonSize.Small,
            loading = loading,
            fillWidth = false,
        )
    })
}

/** A toast that slides in (from the top for this legacy host; prefer [RvToastHost] above the nav). */
@Composable
fun TopToast(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(RvMotion.tween(RvMotion.STATE)) { -it } + fadeIn(RvMotion.tween(RvMotion.MICRO)),
        exit = slideOutVertically(RvMotion.tween(RvMotion.MICRO, RvMotion.EmphasizedAccelerate)) { -it } + fadeOut(RvMotion.tween(RvMotion.MICRO)),
    ) { content() }
}

/** What a toast means: picks the icon and its colour. Icon colour plus words, never colour alone. */
enum class RvToastKind { Success, Error, Warning, Info }

/**
 * Toast (2a): Surface 3, radius 16, a 20 icon in the meaning colour, Label text and an optional
 * text action ("View", "Retry"). [symbol] overrides the kind's icon.
 */
@Composable
fun RvToast(
    message: String,
    modifier: Modifier = Modifier,
    symbol: String = "checkmark.circle.fill",
    actionTitle: String? = null,
    onAction: (() -> Unit)? = null,
    kind: RvToastKind = RvToastKind.Success,
) {
    val (icon, tint) = when (kind) {
        RvToastKind.Success -> RvIcons.Done to Rv.Success
        RvToastKind.Error -> RvIcons.Warning to Rv.RedText
        RvToastKind.Warning -> RvIcons.Offline to Rv.Warning
        RvToastKind.Info -> RvIcons.Info to Rv.TextMuted
    }
    val glyph = if (symbol == "checkmark.circle.fill") icon else RvIcons.of(symbol)
    Row(
        modifier
            .padding(horizontal = RvSpace.gutter)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface3)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(start = RvSpace.l, end = RvSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Icon(glyph, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(message, style = RvType.label, color = Rv.Text, modifier = Modifier.weight(1f).padding(vertical = RvSpace.m))
        if (actionTitle != null && onAction != null) TextAction(actionTitle, onAction, modifier = Modifier.padding(end = RvSpace.s))
    }
}

/** One toast request for [RvToastState]. */
class RvToastMessage(
    val message: String,
    val kind: RvToastKind = RvToastKind.Success,
    val actionTitle: String? = null,
    val onAction: (() -> Unit)? = null,
) {
    internal val id = System.nanoTime()
}

/** App-wide toast queue (one at a time). Show with `LocalToaster.current?.show("2,000 tokens loaded")`. */
class RvToastState {
    var current by mutableStateOf<RvToastMessage?>(null)
        private set

    fun show(message: String, kind: RvToastKind = RvToastKind.Success, actionTitle: String? = null, onAction: (() -> Unit)? = null) {
        current = RvToastMessage(message, kind, actionTitle, onAction)
    }

    fun dismiss() {
        current = null
    }
}

/** The app's toast host, provided by RootView. Null outside the signed-in app. */
val LocalToaster = staticCompositionLocalOf<RvToastState?> { null }

/**
 * Renders [state]'s toast: placed by the caller just above the bottom nav. Stays 4 s (longer with
 * an action, for TalkBack), swipe sideways to dismiss.
 */
@Composable
fun RvToastHost(state: RvToastState, modifier: Modifier = Modifier) {
    val toast = state.current
    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(if (toast.actionTitle != null) 6000 else 4000)
            if (state.current === toast) state.dismiss()
        }
    }
    var dragX by remember(toast) { mutableStateOf(0f) }
    AnimatedVisibility(
        visible = toast != null,
        modifier = modifier,
        enter = slideInVertically(RvMotion.tween(RvMotion.STATE)) { it / 2 } + fadeIn(RvMotion.tween(RvMotion.MICRO)),
        exit = fadeOut(RvMotion.tween(RvMotion.MICRO)),
    ) {
        val shown = remember { mutableStateOf(toast) }
        if (toast != null) shown.value = toast
        val t = shown.value ?: return@AnimatedVisibility
        RvToast(
            t.message,
            Modifier
                .padding(bottom = RvSpace.s)
                .graphicsLayer {
                    translationX = dragX
                    alpha = 1f - (kotlin.math.abs(dragX) / (size.width.coerceAtLeast(1f))).coerceIn(0f, 1f)
                }
                .draggable(
                    rememberDraggableState { dragX += it },
                    Orientation.Horizontal,
                    onDragStopped = { v ->
                        if (kotlin.math.abs(dragX) > 120f || kotlin.math.abs(v) > 1200f) state.dismiss() else dragX = 0f
                    },
                ),
            actionTitle = t.actionTitle,
            onAction = t.onAction?.let { action -> { action(); state.dismiss() } },
            kind = t.kind,
        )
    }
}

/**
 * Bottom sheet (2a): Surface 1, top radius 24, 1dp top highlight (9%), 36×4 handle bone 30%,
 * optional [title] (Title 18/600), scrim black 72%. Use [RvSheetOption] for choice rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RvBottomSheet(
    onDismiss: () -> Unit,
    skipPartiallyExpanded: Boolean = true,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded),
        containerColor = Rv.Surface1,
        contentColor = Rv.Text,
        scrimColor = Rv.Scrim,
        shape = RvRadius.shapeSheetTop,
        tonalElevation = 0.dp,
        dragHandle = { Box(Modifier.padding(top = RvSpace.m, bottom = RvSpace.s).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Rv.Text.copy(alpha = 0.3f))) },
        modifier = Modifier.sheetHighlight(),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)) {
            if (title != null) {
                Text(title, style = RvType.title, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.xs, bottom = RvSpace.s).semantics { heading() })
            }
            content()
        }
    }
}

/** Sheet container drawn inline (sticky bottom sheets such as "Choose a pass"): Surface 1, top radius 24, top highlight. */
@Composable
fun RvSheetSurface(modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(RvSpace.gutter), content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .sheetHighlight()
            .clip(RvRadius.shapeSheetTop)
            .background(Rv.Surface1)
            .padding(contentPadding),
        content = content,
    )
}

private fun Modifier.sheetHighlight(): Modifier = drawWithContent {
    drawContent()
    val r = RvRadius.sheet.toPx()
    drawLine(Rv.Hairline9, Offset(r, 0.5f), Offset(size.width - r, 0.5f), 1.dp.toPx())
}

/** Choice row in a sheet: 48 tall; selected Bone 600 + Done icon, others Muted. */
@Composable
fun RvSheetOption(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = RvSpace.touch)
            .semantics { this.selected = selected }
            .pressable(role = Role.RadioButton, pressedScale = 1f, focusShape = RvRadius.shapeThumb, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = if (selected) RvType.bodyStrong else RvType.body, color = if (selected) Rv.Text else Rv.TextMuted, modifier = Modifier.weight(1f))
        if (selected) Icon(RvIcons.Done, null, tint = Rv.Text, modifier = Modifier.size(20.dp))
    }
}

// ───────────────────────── Frosted glass ─────────────────────────

/**
 * Height of everything floating over the bottom of a tab (the glass tab bar, the LIVE pay bar and the
 * gesture inset). Tab root screens let their content scroll under it and add it to their bottom content
 * padding. Pushed screens hide the tab bar and read 0 here; see [LocalPushedInset].
 */
val LocalTabBarInset = compositionLocalOf { 0.dp }

/** What still floats over a pushed screen: the gesture inset, plus the LIVE pay bar when it is shown. */
val LocalPushedInset = compositionLocalOf { 0.dp }

/** One per screen: `val haze = rememberRvHaze()`, then `Modifier.rvHazeSource(haze)` on the scrolling content. */
@Composable
fun rememberRvHaze(): HazeState = remember { HazeState() }

/** Marks the content that frosted bars on this screen blur. */
fun Modifier.rvHazeSource(state: HazeState?): Modifier = if (state == null) this else haze(state)

/**
 * Bottom bar container (2a: opaque Surface 1 with an 8% top hairline, no blur). [hazeState] is
 * accepted for existing call sites and ignored. Callers add their own padding.
 */
@Composable
fun RvFrostedBar(@Suppress("UNUSED_PARAMETER") hazeState: HazeState?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .background(Rv.Surface1)
            .drawBehind { drawLine(Rv.Hairline8, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) },
        content = content,
    )
}

/** Translucent scrim colour for overlays drawn above content. */
val ScrimColor: Color get() = Rv.Scrim

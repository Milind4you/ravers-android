package com.ravers.app.core.components

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.delay

// Design direction 3 ("show the features"): pieces that put RAVERS's own features up front.
// See docs/design-system-3.md.

/** Delay between items of one staggered entrance, and the last index that still waits. */
const val ENTRANCE_STEP_MS = 60L
const val ENTRANCE_LIMIT = 6

/**
 * Rise-and-fade the first time this element composes (not while TalkBack explores by touch), [index] steps after the first. Graphics layer
 * only, so it never relayouts. Skipped under reduced motion and when [play] is false; [play] is read
 * once, so a row composed again later (scrolling back) does not replay.
 */
fun Modifier.rvEntrance(index: Int = 0, play: Boolean = true, rise: Int = 20): Modifier = composed {
    val reduced = LocalReducedMotion.current
    // While alpha is 0 the node is hidden from TalkBack, so with touch exploration on, skip the rise
    // and let TalkBack land on the card at once.
    val a11y = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    val animate = remember { play && !reduced && a11y?.isTouchExplorationEnabled != true }
    if (!animate) return@composed Modifier
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index.coerceIn(0, ENTRANCE_LIMIT) * ENTRANCE_STEP_MS)
        progress.animateTo(1f, RvMotion.tweenSpec(false, RvMotion.SLOW, RvMotion.EmphasizedDecelerate))
    }
    Modifier.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * rise.dp.toPx()
    }
}

/**
 * [target] counted up from 70% of itself the first time it shows (450 ms, eased), then it follows
 * changes directly. Starting near the amount, never at 0, so a balance never looks empty for a beat.
 * Reduced motion, or [play] false (a row composed again), shows the number at once. Speak the real
 * number, not this one.
 */
@Composable
fun rememberCountUp(target: Long, play: Boolean = true): Long {
    val reduced = LocalReducedMotion.current
    val skip = remember { reduced || !play }
    var shown by remember { mutableLongStateOf(if (skip) target else (target * COUNT_UP_FROM).toLong()) }
    var counted by remember { mutableStateOf(skip) }
    LaunchedEffect(target) {
        if (counted) { shown = target; return@LaunchedEffect }
        val from = (target * COUNT_UP_FROM).toLong()
        val anim = Animatable(0f)
        anim.animateTo(1f, tween(COUNT_UP_MS, easing = LinearOutSlowInEasing)) { shown = from + ((target - from) * value).toLong() }
        shown = target
        counted = true
    }
    return shown
}

private const val COUNT_UP_MS = 450
private const val COUNT_UP_FROM = 0.7f

/**
 * Outlined feature tag with a leading icon ("3D venue", "Rides"). Sentence case, Label 600 in Muted,
 * 1dp Hairline 14 ring, pill. Without [onClick] it is a plain fact (no border, so it never reads as
 * a button); with [onClick] it is a small link: ring, trailing chevron, 48dp touch target.
 */
@Composable
fun RvFeatureTag(icon: ImageVector, text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val shape = RvRadius.shapePill
    val base = if (onClick != null) {
        modifier
            .heightIn(min = RvSpace.touch)
            .pressable(onClickLabel = "Open $text", pressedScale = 0.96f, focusShape = shape, onClick = onClick)
            .clearAndSetSemantics { contentDescription = text; role = Role.Button }
    } else {
        modifier.clearAndSetSemantics { contentDescription = text }
    }
    Box(base, contentAlignment = Alignment.Center) {
        Row(
            (if (onClick != null) Modifier.border(1.dp, Rv.Hairline14, shape) else Modifier)
                .padding(horizontal = if (onClick != null) RvSpace.s + RvSpace.xxs else 0.dp, vertical = RvSpace.xs + RvSpace.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.xs + RvSpace.xxs),
        ) {
            Icon(icon, null, tint = Rv.TextMuted, modifier = Modifier.size(14.dp))
            Text(text, style = RvType.captionStrong, color = if (onClick != null) Rv.Text else Rv.TextMuted, maxLines = 1)
            if (onClick != null) Icon(RvIcons.ChevronRight, null, tint = Rv.TextDim, modifier = Modifier.size(12.dp))
        }
    }
}

/**
 * Several plain (non-clickable) feature tags spoken as one sentence ("Includes 3D venue, Community,
 * Rides") instead of one TalkBack stop each.
 */
fun Modifier.featureTagsSemantics(prefix: String, texts: List<String>): Modifier =
    clearAndSetSemantics { contentDescription = prefix + texts.joinToString(", ") }

/**
 * The promise card that opens a tab: what RAVERS does here, in one line. Outlined, radius 24, hero
 * padding 24. Red-dot eyebrow, Display M headline, optional Label Muted body, then [content] (tags,
 * a picker, buttons). Rises in on first show unless [playEntrance] is false (a list row composed again).
 */
@Composable
fun RvPromiseCard(
    eyebrow: String,
    headline: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    entranceIndex: Int = 0,
    playEntrance: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    RvCard(modifier.fillMaxWidth().rvEntrance(entranceIndex, playEntrance), padding = RvSpace.cardHero, onClick = onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            // Eyebrow and headline are one heading, so heading navigation hears the feature's name too.
            Column(Modifier.semantics(mergeDescendants = true) { heading() }, verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                RvEyebrow(eyebrow)
                Text(headline, style = RvType.displayM, color = Rv.Text)
            }
            body?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
            content?.invoke(this)
        }
    }
}


/**
 * A 6dp Lime dot that breathes (alpha 1 to 0.35, 1.4 s) to mark something live tonight. Holds still
 * under reduced motion. Decorative: the word next to it says "Tonight".
 */
@Composable
fun RvLiveDot(modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val alpha = if (reduced) 1f else {
        val t = rememberInfiniteTransition(label = "liveDot")
        t.animateFloat(1f, 0.35f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "liveDotAlpha").value
    }
    Box(modifier.size(6.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(Rv.Lime))
}

/**
 * Lands its content like an ink stamp the first time it shows: from 1.35x and faded to 1x, with a
 * short settle (spring, medium bounce, about 350 ms). Shown at rest under reduced motion or when
 * [play] is false.
 */
fun Modifier.rvStampIn(play: Boolean = true): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val animate = remember { play && !reduced }
    if (!animate) return@composed this
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 500f)) }
    graphicsLayer {
        val v = p.value
        val sc = 1.35f - 0.35f * v
        scaleX = sc; scaleY = sc
        alpha = v.coerceIn(0f, 1f)
    }
}

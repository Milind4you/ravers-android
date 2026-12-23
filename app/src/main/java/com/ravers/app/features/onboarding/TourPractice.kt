package com.ravers.app.features.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * The practice card of the app tour (iOS TourPractice.swift). A swipe on a real card would send a like to a real
 * person, so this one stands in for it.
 */

/** Which way a card was swiped, once it went far enough. */
enum class TourSwipe {
    Like, Pass;

    companion object {
        fun of(x: Float): TourSwipe? = if (x > 80f) Like else if (x < -80f) Pass else null
    }
}

@Composable
internal fun TourSwipeCard(tour: Walkthrough, enabled: Boolean, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    var passed by remember { mutableStateOf(false) }
    val shape = RvRadius.shapeCard
    val dp = x.value / density
    val edge = when { tour.done || dp > 20 -> Rv.Success; dp < -20 -> Rv.TextDim; else -> Rv.Hairline12 }
    // The light is on where the card lies, so the tag stays outside of what moves.
    Box(modifier.tourSpot(TourSpot.Swipe).clearAndSetSemantics { }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = x.value
                    rotationZ = if (reduced) 0f else x.value / density / 18f
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .clip(shape).background(Rv.Surface2)
                .border(if (tour.done || abs(dp) > 20) 2.dp else 1.dp, edge, shape)
                .draggable(
                    rememberDraggableState { d -> scope.launch { x.snapTo(x.value + d) } }, Orientation.Horizontal,
                    enabled = enabled && !tour.done,
                    onDragStopped = {
                        val way = TourSwipe.of(x.value / density)
                        if (way == TourSwipe.Like) tour.pressed(TourSpot.Swipe)
                        if (way == TourSwipe.Pass) passed = true
                        scope.launch { x.animateTo(0f, RvMotion.springSpec(reduced, 0.72f, 250f)) }
                    },
                ),
        ) {
            Column(
                Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RvSpace.m, Alignment.CenterVertically),
            ) {
                if (tour.done) {
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                        Face("headphones")
                        Icon(RvIcons.of("heart.fill"), null, tint = Rv.Red, modifier = Modifier.size(34.dp))
                        Face("person.fill")
                    }
                    Text("It's a Match", style = RvType.displayM, color = Rv.Text)
                } else {
                    Face("headphones")
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text("Practice raver", style = RvType.title, color = Rv.Text)
                        Text(
                            if (passed) "That's a pass. Now try right." else "Techno, sunrise sets, front left",
                            style = RvType.label, color = Rv.TextMuted,
                        )
                    }
                }
            }
            if (!tour.done) {
                Stamp("Like", Rv.Success, (dp / 80).coerceIn(0f, 1f), Modifier.align(Alignment.TopStart))
                Stamp("Pass", Rv.TextMuted, (-dp / 80).coerceIn(0f, 1f), Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

@Composable
private fun Face(symbol: String) {
    Box(Modifier.size(72.dp).clip(CircleShape).background(Color.Black), Alignment.Center) {
        Icon(RvIcons.of(symbol), null, tint = Rv.Red, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun Stamp(text: String, color: Color, alpha: Float, modifier: Modifier) {
    Text(
        text, style = RvType.title, color = color,
        modifier = modifier.graphicsLayer { this.alpha = alpha }.padding(RvSpace.l)
            .border(2.dp, color, RvRadius.shapeThumb).padding(horizontal = RvSpace.m, vertical = RvSpace.xs),
    )
}

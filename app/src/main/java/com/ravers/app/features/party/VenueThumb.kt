package com.ravers.app.features.party

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/** Height of the drawn plan. */
private val ThumbHeight = 120.dp
/** How long the outlines take to draw in, and how long after the card shows they start. */
private const val DRAW_MS = 900
private const val DRAW_DELAY_MS = 120

/**
 * The party's room plan as a small line drawing (Night tab, direction 3): stage outlined in Signal with a
 * small "Stage" label inside when it fits, standing zones in Bone at 50%, 120 tall, beside "Walk the
 * venue in 3D" and a chevron. Outlined like the page's 2b cards (black, Hairline 12 ring, radius 24).
 * The outlines draw in once ([play]); [onPlayed] lets the page remember that, so coming back to Night
 * shows them drawn. Reduced motion shows them drawn at once. One TalkBack node; tapping opens the
 * Venue tab via [onOpen].
 */
@Composable
internal fun VenueThumb(
    plan: VenuePlan,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    play: Boolean = true,
    onPlayed: () -> Unit = {},
) {
    val reduced = LocalReducedMotion.current
    val textMeasurer = rememberTextMeasurer()
    val animate = remember { play && !reduced }
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (animate) {
            progress.animateTo(1f, tween(DRAW_MS, delayMillis = DRAW_DELAY_MS, easing = RvMotion.EaseOut))
        }
        onPlayed()
    }

    val shape = RvRadius.shapeCard
    val zones = plan.zones.size
    val label = "Venue map: stage and " + (if (zones == 1) "1 zone" else "$zones zones") + ". Walk the venue in 3D"
    // Keep the room's proportions; very wide or deep rooms are clamped so the text keeps its room.
    val thumbWidth = (ThumbHeight * (plan.width / plan.depth).coerceIn(0.8f, 1.4f))

    Row(
        modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Open the Venue tab", pressedScale = 0.99f, focusShape = shape, onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
            }
            .clip(shape)
            .background(Rv.Background)
            .border(1.dp, Rv.Hairline12, shape)
            .padding(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Box(
            Modifier
                .width(thumbWidth)
                .height(ThumbHeight)
                .drawWithCache {
                    val pad = 8.dp.toPx()
                    val availW = size.width - pad * 2
                    val availH = size.height - pad * 2
                    val scale = minOf(availW / plan.width, availH / plan.depth)
                    val offX = pad + (availW - plan.width * scale) / 2f
                    val offZ = pad + (availH - plan.depth * scale) / 2f
                    fun outline(a: Area, r: Float): Path = Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = offX + (a.x0 - plan.minX) * scale,
                                top = offZ + (a.z0 - plan.minZ) * scale,
                                right = offX + (a.x1 - plan.minX) * scale,
                                bottom = offZ + (a.z1 - plan.minZ) * scale,
                                cornerRadius = CornerRadius(r),
                            ),
                        )
                    }
                    val corner = 4.dp.toPx()
                    val stagePath = outline(plan.stage, corner)
                    val zonePaths = plan.zones.map { outline(it.area, corner) }
                    val stageMeasure = PathMeasure().apply { setPath(stagePath, true) }
                    val zoneMeasures = zonePaths.map { p -> PathMeasure().apply { setPath(p, true) } }
                    val segment = Path()
                    val stageStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    val zoneStroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                    val zoneColor = Rv.Bone.copy(alpha = 0.5f)
                    // "Stage" inside the stage outline, only when it fits with room around it at the
                    // current font size; a tiny label that would touch the lines is left out.
                    val stageBox = stagePath.getBounds()
                    val stageLabel = textMeasurer.measure("Stage", RvType.caption.copy(color = Rv.TextDim), maxLines = 1)
                    val labelRoom = stageStroke.width + 2.dp.toPx()
                    val labelFits = stageLabel.size.width <= stageBox.width - labelRoom * 2 &&
                        stageLabel.size.height <= stageBox.height - stageStroke.width * 2
                    val labelAt = Offset(
                        stageBox.center.x - stageLabel.size.width / 2f,
                        stageBox.center.y - stageLabel.size.height / 2f,
                    )
                    onDrawBehind {
                        // Read in the draw phase only, so the draw-in never recomposes the card.
                        val p = progress.value
                        val stageP = (p / 0.6f).coerceIn(0f, 1f)
                        val zoneP = ((p - 0.25f) / 0.75f).coerceIn(0f, 1f)
                        if (zoneP >= 1f) {
                            zonePaths.forEach { drawPath(it, zoneColor, style = zoneStroke) }
                        } else if (zoneP > 0f) {
                            zoneMeasures.forEach { m ->
                                segment.reset()
                                m.getSegment(0f, m.length * zoneP, segment, true)
                                drawPath(segment, zoneColor, style = zoneStroke)
                            }
                        }
                        if (labelFits && stageP > 0f) drawText(stageLabel, topLeft = labelAt, alpha = stageP)
                        if (stageP >= 1f) {
                            drawPath(stagePath, Rv.Red, style = stageStroke)
                        } else if (stageP > 0f) {
                            segment.reset()
                            stageMeasure.getSegment(0f, stageMeasure.length * stageP, segment, true)
                            drawPath(segment, Rv.Red, style = stageStroke)
                        }
                    }
                },
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text("Walk the venue in 3D", style = RvType.bodyStrong, color = Rv.Text)
            Text("See the stage and where each pass gets you", style = RvType.label, color = Rv.TextMuted)
        }
        Icon(RvIcons.ChevronRight, null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
    }
}

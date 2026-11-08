package com.ravers.app.features.wallet

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.times
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import com.ravers.app.R
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlin.math.PI
import kotlin.math.sin

private const val INTRO_SEEN_KEY = "wallet.rave_tokens_intro_seen.v1"

private data class IntroPage(val line1: String, val accent: String, val tail: String, val body: String)

private val IntroPages = listOf(
    IntroPage("One night.", "One", " wallet.", "Load Rave Tokens for the event, then pay at every bar and food stall by showing a code. No cash, no cards, no queue for change."),
    IntroPage("Works with", "no", " signal.", "No network in the warehouse? Your phone makes the code on its own and the bar checks it."),
    IntroPage("Spend it", "tonight", ".", "${RaveTokens.RATE_NOTE}. Tokens work only at that event and expire when the set ends. They can't be refunded."),
)

/**
 * Shows the Rave Tokens intro once per account, the first time the user reaches any Rave Tokens
 * screen. Any way out (GET STARTED, skip, back) counts as seen.
 */
@Composable
fun RaveTokensIntroGate() {
    if (!walletVisible()) return
    val prefs = LocalSession.current.localPrefs
    var show by remember { mutableStateOf(prefs.json(INTRO_SEEN_KEY, Boolean.serializer()) != true) }
    val done = {
        prefs.putJson(INTRO_SEEN_KEY, Boolean.serializer(), true)
        show = false
    }
    FullScreenCover(isPresented = show, onDismiss = done) { RaveTokensIntro(onDone = done) }
}

@Composable
fun RaveTokensIntro(onDone: () -> Unit) {
    val pager = rememberPagerState { IntroPages.size }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val last = pager.currentPage == IntroPages.lastIndex

    Box(
        Modifier
            .fillMaxSize()
            .background(Rv.Background)
            .drawBehind {
                // Red light bleeding in from two corners, like the stage wash in the brand art.
                drawCircle(Brush.radialGradient(listOf(Rv.Red.copy(alpha = 0.55f), Color.Transparent), center = Offset(0f, 0f), radius = size.width * 0.75f), radius = size.width * 0.75f, center = Offset(0f, 0f))
                drawCircle(Brush.radialGradient(listOf(Rv.RedDeep.copy(alpha = 0.6f), Color.Transparent), center = Offset(size.width, size.height * 0.72f), radius = size.width * 0.8f), radius = size.width * 0.8f, center = Offset(size.width, size.height * 0.72f))
            },
    ) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // Header: brand mark + wordmark, page dots.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.ic_brand_mark), null, Modifier.size(44.dp).graphicsLayer { scaleX = 1.6f; scaleY = 1.6f })
                Text("RAVERS.IN", style = RvType.titleM, color = Rv.Text)
                Spacer(Modifier.weight(1f))
                PageDots(pager.currentPage, IntroPages.size)
            }

            CoinStack(Modifier.fillMaxWidth().weight(1f))

            HorizontalPager(pager, Modifier.fillMaxWidth()) { i ->
                val page = IntroPages[i]
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                ) {
                    Text(
                        buildAnnotatedString {
                            append(page.line1.uppercase())
                            append("\n")
                            withStyle(SpanStyle(color = Rv.Red)) { append(page.accent.uppercase()) }
                            append(page.tail.uppercase())
                        },
                        style = RvType.displayM.copy(fontSize = 28.sp, lineHeight = 32.sp),
                        color = Rv.Text,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(page.body, style = RvType.body, color = Rv.TextMuted, textAlign = TextAlign.Center, minLines = 3)
                }
            }

            Column(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(top = RvSpace.xl, bottom = RvSpace.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                RvButton(
                    if (last) "GET STARTED  →" else "NEXT  →",
                    onClick = {
                        haptics.tick()
                        if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    },
                    modifier = Modifier.clip(RoundedCornerShape(percent = 50)),
                )
                Box(
                    Modifier
                        .height(RvSpace.touch)
                        .pressable(onClickLabel = "Skip the intro", onClick = onDone)
                        .padding(horizontal = RvSpace.l),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (last) " " else "Skip", style = RvType.label, color = Rv.TextDim)
                }
            }
        }
    }
}

@Composable
private fun PageDots(current: Int, count: Int) {
    Row(
        Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Rv.Surface2)
            .padding(horizontal = RvSpace.m, vertical = RvSpace.s)
            .semantics { contentDescription = "Page ${current + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        repeat(count) { i ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (i == current) Rv.Red else Rv.TextDim.copy(alpha = 0.5f)))
        }
    }
}

/** Three Rave Token coins floating in a red orbit, with sparkles. Holds still under reduced motion. */
@Composable
private fun CoinStack(modifier: Modifier) {
    val reduced = LocalReducedMotion.current
    val t = if (reduced) 0f else {
        val inf = rememberInfiniteTransition(label = "coins")
        val v by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(4_800, easing = LinearEasing), RepeatMode.Restart), label = "float")
        v
    }
    BoxWithConstraints(modifier.semantics { contentDescription = "Rave Token coins" }, contentAlignment = Alignment.Center) {
        val s = minOf(maxWidth, maxHeight)
        // Orbit rings and sparkles behind the coins.
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            rotate(-24f, c) {
                drawOval(
                    Rv.Red.copy(alpha = 0.75f),
                    topLeft = Offset(c.x - size.width * 0.46f, c.y - size.minDimension * 0.17f),
                    size = Size(size.width * 0.92f, size.minDimension * 0.34f),
                    style = Stroke(width = 2.dp.toPx()),
                )
                drawOval(
                    Rv.Red.copy(alpha = 0.18f),
                    topLeft = Offset(c.x - size.width * 0.46f, c.y - size.minDimension * 0.17f),
                    size = Size(size.width * 0.92f, size.minDimension * 0.34f),
                    style = Stroke(width = 10.dp.toPx()),
                )
            }
            val twinkle = 0.55f + 0.45f * sin(2 * PI * t).toFloat()
            sparkle(Offset(size.width * 0.86f, size.height * 0.1f), 18.dp.toPx(), twinkle)
            sparkle(Offset(size.width * 0.14f, size.height * 0.86f), 14.dp.toPx(), 1.5f - twinkle)
            listOf(0.18f to 0.18f, 0.78f to 0.36f, 0.08f to 0.52f, 0.9f to 0.74f, 0.7f to 0.94f, 0.36f to 0.04f).forEach { (x, y) ->
                drawCircle(Rv.Red, radius = 3.dp.toPx(), center = Offset(size.width * x, size.height * y))
            }
        }
        val bob = { phase: Float -> (sin(2 * PI * (t + phase)).toFloat() * 6f).dp }
        Coin(0.40f * s, Modifier.offset(x = 0.12f * s, y = -0.30f * s + bob(0.0f)), tilt = 52f, spin = -14f)
        Coin(0.46f * s, Modifier.offset(x = -0.20f * s, y = -0.04f * s + bob(0.33f)), tilt = 56f, spin = 8f)
        Coin(0.56f * s, Modifier.offset(x = 0.14f * s, y = 0.22f * s + bob(0.66f)).zIndex(1f), tilt = 50f, spin = -18f)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.sparkle(at: Offset, r: Float, alpha: Float) {
    val a = alpha.coerceIn(0f, 1f)
    val p = Path().apply {
        moveTo(at.x, at.y - r); lineTo(at.x + r * 0.12f, at.y - r * 0.12f); lineTo(at.x + r, at.y)
        lineTo(at.x + r * 0.12f, at.y + r * 0.12f); lineTo(at.x, at.y + r); lineTo(at.x - r * 0.12f, at.y + r * 0.12f)
        lineTo(at.x - r, at.y); lineTo(at.x - r * 0.12f, at.y - r * 0.12f); close()
    }
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.35f * a), Color.Transparent), at, r * 1.4f), r * 1.4f, at)
    drawPath(p, Color.White.copy(alpha = a))
}

/** One coin: a red-rimmed dark disc with the brand mark, tipped back in 3D with a ridged edge and a red glow. */
@Composable
private fun Coin(diameter: Dp, modifier: Modifier, tilt: Float, spin: Float) {
    Box(
        modifier
            .size(diameter)
            .graphicsLayer {
                rotationZ = spin
                rotationX = tilt
                cameraDistance = 14f * density
            },
        contentAlignment = Alignment.Center,
    ) {
        // Glow.
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = 1.35f; scaleY = 1.35f }
                .background(Brush.radialGradient(listOf(Rv.Red.copy(alpha = 0.55f), Color.Transparent)), CircleShape),
        )
        // Edge: stacked discs below the face give the coin its thickness.
        val edge = diameter * 0.075f
        repeat(6) { i ->
            Box(
                Modifier.fillMaxSize().offset(y = edge * (6 - i) / 6f).clip(CircleShape)
                    .background(if (i % 2 == 0) Color(0xFF1C0A0D) else Color(0xFF2A0E12))
                    .border(1.dp, Rv.Red.copy(alpha = 0.35f), CircleShape),
            )
        }
        // Face.
        Box(
            Modifier.fillMaxSize().clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFF26262C), Color(0xFF09090B))))
                .border(diameter * 0.03f, Brush.linearGradient(listOf(Rv.Red, Color.White.copy(alpha = 0.7f), Rv.RedDeep)), CircleShape)
                .padding(diameter * 0.07f)
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_brand_mark),
                null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = 1.5f; scaleY = 1.5f },
            )
        }
    }
}

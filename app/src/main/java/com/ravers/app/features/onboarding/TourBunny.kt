package com.ravers.app.features.onboarding

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/*
 * The full-body Rave Bunny of the app tour (iOS TourBunny.swift). Its moves are short picture loops rendered from the
 * mascot's 3D file (mascot/scripts/tour.py). It walks, climbs and hops from button to button.
 */

/** The bunny's moves. The names are the picture names in assets/tour. [rate] is pictures a second. */
enum class TourMove(val count: Int = 16, val rate: Float = 12f) {
    Wave, Swipe, Scan, Love, Signal, Dance, Thumbsup, Peace, Hop(8),
    Walkl(12), Walkr(12), Climb(8), Up(12), Down(12), Tap(12, 16f), Cheer(10, 14f), Duck(8, 14f);

    val files: List<String> get() = List(count) { "tour/${name.lowercase()}_${it.toString().padStart(2, '0')}.webp" }

    companion object {
        /** Needed at every step. Walking in comes first. */
        val always = listOf(Walkr, Walkl, Climb, Hop, Up, Down, Tap, Cheer, Duck)
    }
}

/** What the bunny does [seconds] after it arrived: its own move, then pointing, then a tapping foot now and again. */
fun tourIdleMove(own: TourMove?, points: TourPlan.Points, seconds: Float): TourMove {
    val point = when (points) {
        TourPlan.Points.Up -> TourMove.Up
        TourPlan.Points.Down -> TourMove.Down
        TourPlan.Points.Nowhere -> return own ?: TourMove.Wave
    }
    if (own != null && seconds < 2.7f) return own
    return if (seconds >= 8 && (seconds - 8) % 6 < 2.25f) TourMove.Tap else point
}

/** The pictures in memory: the walking ones, and the moves this step and the next one need. */
object TourFrames {
    private val ready = mutableStateMapOf<TourMove, List<ImageBitmap>>()
    private var wanted: List<TourMove> = emptyList()
    private var latest: ImageBitmap? = null

    suspend fun want(assets: AssetManager, moves: List<TourMove>) {
        wanted = moves
        ready.keys.toList().forEach { if (it !in moves) ready.remove(it) }
        for (move in moves) {
            if (move in ready) continue
            val pictures = withContext(Dispatchers.IO) {
                move.files.mapNotNull { f ->
                    runCatching { assets.open(f).use(BitmapFactory::decodeStream) }.getOrNull()?.apply { prepareToDraw() }?.asImageBitmap()
                }
            }
            if (move in wanted && pictures.isNotEmpty()) ready[move] = pictures
        }
    }

    fun has(move: TourMove): Boolean = move in ready

    fun picture(move: TourMove, i: Int): ImageBitmap? {
        ready[move]?.let { latest = it[i.mod(it.size)] }
        return latest
    }

    fun clear() {
        wanted = emptyList()
        ready.clear()
        latest = null
    }
}

/** What to draw right now. [rise] is how far off the ground it is. */
class TourLook(val at: TourStance, val move: TourMove, val picture: Int, val rise: Float = 0f, val alpha: Float = 1f, val shadow: Boolean = true)

/** Where the bunny is and what it is doing. The overlay tells it to go; the drawing reads it. Places in dp, times in ns. */
class TourPen {
    var at: TourStance? = null
        private set
    private var legs: List<TourLeg> = emptyList()
    private var leftAt = 0L
    private var fromHeight = 0f
    private var toHeight = 0f
    var arrivedAt = 0L
    /** A cheer or a stomp in between, and when it started. */
    private var extra: Pair<TourMove, Long>? = null
    private var jump: Triple<TourStance, Offset, Long>? = null

    /** Sends the bunny on its way. */
    fun go(to: TourStance, now: Long = System.nanoTime()) {
        // The first time it walks in from the side.
        val from = at ?: TourStance(-to.height * 0.5f, to.feet, to.height)
        fromHeight = from.height
        toHeight = to.height
        legs = TourPath.legs(from, to)
        leftAt = now
        extra = null
        jump = null
    }

    /** Somebody can't wait. */
    fun hurry() { legs = emptyList() }

    fun onItsWay(now: Long = System.nanoTime()): Boolean = TourPath.at((now - leftAt) / 1e9f, legs) != null

    fun play(move: TourMove) { extra = move to System.nanoTime() }

    /** Into the middle of the Rave Bunny button. */
    fun jump(to: Offset) { at?.let { jump = Triple(it, to, System.nanoTime()) } }

    /** [resting] is what it does when it stands still, and for how long already. */
    fun look(now: Long, stand: TourStance, resting: Pair<TourMove, Float>): TourLook {
        jump?.let { (from, to, since) ->
            val t = ((now - since) / 1e9f / JUMP_SECONDS).coerceIn(0f, 1f)
            val e = tourHopTravel(t)
            val height = from.height + (BUTTON_HEIGHT - from.height) * e
            val here = TourStance(from.x + (to.x - from.x) * e, from.feet + (to.y + BUTTON_HEIGHT / 2 - from.feet) * e, height)
            return TourLook(here, TourMove.Hop, (t * 7).toInt(), tourHopRise(t) * 50, 1 - ((t - 0.85f) / 0.15f).coerceAtLeast(0f), shadow = false)
        }
        val time = (now - leftAt) / 1e9f
        TourPath.at(time, legs)?.let { (leg, part) ->
            val whole = TourPath.seconds(legs)
            val height = fromHeight + (toHeight - fromHeight) * (if (whole > 0) (time / whole).coerceIn(0f, 1f) else 1f)
            val e = if (leg.kind == TourLeg.Kind.Drop) tourHopTravel(part) else part * part * (3 - 2 * part) * 0.35f + part * 0.65f
            val here = TourStance(leg.from.x + (leg.to.x - leg.from.x) * e, leg.from.y + (leg.to.y - leg.from.y) * e, height)
            at = here
            // One round of steps for every bit of the way, so the feet don't slide.
            val steps = leg.way * e / (height * 0.72f)
            return when (leg.kind) {
                TourLeg.Kind.Walk -> TourLook(here, if (leg.to.x < leg.from.x) TourMove.Walkl else TourMove.Walkr, (steps * 12).toInt())
                TourLeg.Kind.Climb -> TourLook(here, TourMove.Climb, (steps * 8).toInt(), shadow = false)
                TourLeg.Kind.Drop -> TourLook(here, TourMove.Hop, (part * 7).toInt(), tourHopRise(part) * 34, shadow = false)
            }
        }
        // The page can move a little under its feet: the bunny rides along.
        val here = at?.let { stand.copy(x = it.x + (stand.x - it.x) * 0.25f, feet = it.feet + (stand.feet - it.feet) * 0.25f) } ?: stand
        at = here
        extra?.let { (move, since) ->
            val picture = ((now - since) / 1e9f * move.rate).toInt().coerceAtLeast(0)
            if (picture < move.count) return TourLook(here, move, picture)
            extra = null
        }
        return TourLook(here, resting.first, (resting.second.coerceAtLeast(0f) * resting.first.rate).toInt())
    }

    companion object {
        const val JUMP_SECONDS = 0.9f
        private const val BUTTON_HEIGHT = 52f
    }
}

/** The empty bit under the shoes in a picture. */
private const val SOLE = 0.055f

/** The bunny's height on a screen, both in dp. */
fun tourBunnyHeight(screen: Size): Float = (screen.height * 0.18f).coerceIn(100f, 150f)

/**
 * Draws the bunny over the area the tour uses. [stand] is where it belongs now, [own] what it does first when it gets
 * there, [after] what it does after a press and when that was.
 */
@Composable
fun TourBunny(pen: TourPen, stand: TourStance, points: TourPlan.Points, own: TourMove?, after: Pair<TourMove, Long>?) {
    val reduced = LocalReducedMotion.current
    var now by remember { mutableLongStateOf(System.nanoTime()) }
    LaunchedEffect(reduced) {
        if (!reduced) while (true) withFrameNanos { now = System.nanoTime() }
    }
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        val time = now
        val look = when {
            // Still picture: the middle of the move.
            reduced -> TourLook(stand, after?.first ?: tourIdleMove(null, points, 0f), 4)
            after != null -> {
                val (move, since) = after
                val t = ((time - since) / 1e9f).coerceAtLeast(0f)
                // Ducking happens once; a cheer goes on.
                pen.look(time, stand, move to if (move == TourMove.Duck) t.coerceAtMost((move.count - 1) / move.rate) else t)
            }
            else -> {
                val t = ((time - pen.arrivedAt) / 1e9f).coerceAtLeast(0f)
                pen.look(time, stand, tourIdleMove(own, points, t) to t)
            }
        }
        fun Float.dp() = this * density
        val height = look.at.height.dp()
        val feet = Offset(look.at.x.dp(), look.at.feet.dp())
        if (look.shadow) {
            // A round shadow, pressed flat.
            val r = height * 0.27f
            scale(1f, 0.16f, feet) {
                drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent), feet, r), r, feet, alpha = look.alpha)
            }
        }
        val middle = Offset(feet.x, feet.y - height * (0.5f - SOLE) - look.rise.dp())
        val halo = height * 0.6f
        drawCircle(Brush.radialGradient(listOf(Rv.ButtonRed.copy(alpha = 0.3f), Color.Transparent), middle, halo), halo, middle, alpha = look.alpha)
        val image = TourFrames.picture(look.move, look.picture) ?: return@Canvas
        val width = height * image.width / image.height
        drawImage(
            image,
            dstOffset = IntOffset((middle.x - width / 2).roundToInt(), (middle.y - height / 2).roundToInt()),
            dstSize = IntSize(width.roundToInt(), height.roundToInt()),
            alpha = look.alpha,
            filterQuality = FilterQuality.Medium,
        )
    }
}

/** Where a tap on the bunny counts. */
internal fun tourBunnyTouch(at: TourStance): Rect =
    Rect(Offset(at.x - at.height * 0.3f, at.feet - at.height * 0.9f), Size(at.height * 0.6f, at.height * 0.9f))

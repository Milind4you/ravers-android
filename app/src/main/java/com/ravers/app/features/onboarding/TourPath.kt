package com.ravers.app.features.onboarding

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.hypot

/*
 * Where Rave Bunny and its bubble go in the app tour (iOS TourPath.swift). Plain sums in dp, so they can be tested.
 */

/** Where the bunny stands: the middle of its feet and its height. */
data class TourStance(val x: Float, val feet: Float, val height: Float)

/** One stretch of the way. */
data class TourLeg(val kind: Kind, val from: Offset, val to: Offset) {
    enum class Kind { Walk, Climb, Drop }

    val way: Float get() = hypot(to.x - from.x, to.y - from.y)
    val seconds: Float get() = when (kind) {
        Kind.Walk -> (way / 230).coerceIn(0.35f, 1.3f)
        Kind.Climb -> (way / 420).coerceIn(0.45f, 1.2f)
        Kind.Drop -> (0.5f + way / 1500).coerceAtMost(0.9f)
    }
}

object TourPath {
    /** Up: walk along, then climb. Down: hop off, then walk along. */
    fun legs(from: TourStance, to: TourStance): List<TourLeg> {
        val a = Offset(from.x, from.feet)
        val b = Offset(to.x, to.feet)
        val across = abs(b.x - a.x) > 12
        val up = a.y - b.y
        if (abs(up) <= 24) return if (across || abs(up) > 1) listOf(TourLeg(TourLeg.Kind.Walk, a, b)) else emptyList()
        if (!across) return listOf(TourLeg(if (up > 0) TourLeg.Kind.Climb else TourLeg.Kind.Drop, a, b))
        return if (up > 0) {
            val corner = Offset(b.x, a.y)
            listOf(TourLeg(TourLeg.Kind.Walk, a, corner), TourLeg(TourLeg.Kind.Climb, corner, b))
        } else {
            val corner = Offset(a.x, b.y)
            listOf(TourLeg(TourLeg.Kind.Drop, a, corner), TourLeg(TourLeg.Kind.Walk, corner, b))
        }
    }

    fun seconds(legs: List<TourLeg>): Float = legs.fold(0f) { sum, leg -> sum + leg.seconds }

    /** The leg at a moment, and how far along it is (0 to 1). Null once the way is over. */
    fun at(time: Float, legs: List<TourLeg>): Pair<TourLeg, Float>? {
        var left = time.coerceAtLeast(0f)
        for (leg in legs) {
            if (left < leg.seconds) return leg to left / leg.seconds
            left -= leg.seconds
        }
        return null
    }
}

/** How far off the ground a hop is, 0 to 1. It crouches first and settles after it has landed. */
fun tourHopRise(t: Float): Float {
    val air = ((t - 0.2f) / 0.6f).coerceIn(0f, 1f)
    return 4 * air * (1 - air)
}

/** How far along the way a hop is, 0 to 1. The feet stay put while it crouches and settles. */
fun tourHopTravel(t: Float): Float {
    val air = ((t - 0.2f) / 0.6f).coerceIn(0f, 1f)
    return air * air * (3 - 2 * air)
}

/** The bunny next to the lit button and the bubble next to the bunny. */
data class TourPlan(val stand: TourStance, val bubble: Rect, val tail: Tail, val points: Points) {
    enum class Points { Up, Down, Nowhere }

    /** The side of the bubble its tail is on, and where along that side. */
    data class Tail(val side: Side, val along: Float)
    enum class Side { Top, Bottom, Start, End }

    companion object {
        const val MARGIN = 16f
        const val GAP = 10f
        /** Room for the bubble's tail. */
        const val TAIL = 12f

        /** Half the bunny's width without the empty edge of its picture. */
        fun half(height: Float): Float = height * 0.34f

        /** The bubble always leaves room for the bunny beside it. */
        fun bubbleWidth(screen: Size, height: Float): Float = minOf(280f, screen.width - MARGIN * 2 - half(height) * 2 - TAIL)

        /** Like coerceIn, but the lower end wins when there is no room. */
        private fun Float.within(low: Float, high: Float) = coerceAtMost(maxOf(low, high)).coerceAtLeast(low)

        /** The tail stays clear of the round corners. */
        private fun along(v: Float, length: Float) = v.within(30f, length - 30f)

        /** [beside] puts the bubble next to the bunny, so the page under it stays in view. */
        fun make(target: Rect?, screen: Size, height: Float, bubble: Size, beside: Boolean = false): TourPlan {
            val half = half(height)
            fun left(x: Float) = (x - bubble.width / 2).within(MARGIN, screen.width - MARGIN - bubble.width)

            if (target == null) {
                val feet = minOf(screen.height * 0.64f, screen.height - MARGIN)
                val at = TourStance(screen.width / 2, feet, height)
                val box = Rect(Offset(left(at.x), maxOf(feet - height - TAIL - bubble.height, MARGIN)), bubble)
                return TourPlan(at, box, Tail(Side.Bottom, along(at.x - box.left, box.width)), Points.Nowhere)
            }

            val above = target.top - GAP
            val below = screen.height - target.bottom - GAP
            val need = height + TAIL + bubble.height + MARGIN / 2
            // Its hand is a little to the right of its feet.
            val x = (target.center.x - height * 0.16f).within(MARGIN + half, screen.width - MARGIN - half)
            val low = target.center.y > screen.height / 2

            if (!beside && above >= need && (low || below < need)) {
                val box = Rect(Offset(left(x), above - height - TAIL - bubble.height), bubble)
                return TourPlan(TourStance(x, above, height), box, Tail(Side.Bottom, along(x - box.left, box.width)), Points.Down)
            }
            if (!beside && below >= need) {
                val feet = target.bottom + GAP + height
                val box = Rect(Offset(left(x), feet + TAIL), bubble)
                return TourPlan(TourStance(x, feet, height), box, Tail(Side.Top, along(x - box.left, box.width)), Points.Up)
            }

            // A big target, or one that asks for it: side by side on the roomier side, over its edge when there is no other way.
            val row = maxOf(height, bubble.height)
            val under = below >= above
            val top = if (under) minOf(target.bottom + GAP, screen.height - MARGIN / 2 - row) else maxOf(above - row, MARGIN / 2)
            val onRight = target.center.x > screen.width * 0.6f
            val at = TourStance(if (onRight) screen.width - MARGIN - half else MARGIN + half, top + row, height)
            val box = Rect(
                Offset(if (onRight) at.x - half - TAIL - bubble.width else at.x + half + TAIL, top + (row - bubble.height) / 2), bubble,
            )
            val mouth = along(at.feet - height * 0.55f - box.top, box.height)
            return TourPlan(at, box, Tail(if (onRight) Side.End else Side.Start, mouth), if (under) Points.Up else Points.Down)
        }

        /** The bubble alone, under the button the bunny has jumped into. */
        fun landed(button: Rect, screen: Size, bubble: Size): TourPlan {
            val x = (button.center.x - bubble.width / 2).within(MARGIN, screen.width - MARGIN - bubble.width)
            val box = Rect(Offset(x, button.bottom + GAP + TAIL), bubble)
            return TourPlan(
                TourStance(button.center.x, button.bottom, 0f), box, Tail(Side.Top, along(button.center.x - x, bubble.width)), Points.Nowhere,
            )
        }
    }
}

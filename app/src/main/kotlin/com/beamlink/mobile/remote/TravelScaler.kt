package com.beamlink.mobile.remote

import kotlin.math.hypot

/** The Mac multiplies scroll deltas by this, so sending points divided by it scrolls exactly that many points. */
private const val MAC_SCROLL_UNIT = 18.0

/**
 * Turns finger travel on the phone into whole Mac points. Slow movement is precise and fast movement covers
 * more ground, like a real trackpad. Fractions carry over, so slow drags are neither lost nor rounded up.
 */
class TravelScaler(private val slowGain: Float, private val fastGain: Float) {
    private var restX = 0f
    private var restY = 0f

    fun reset() {
        restX = 0f
        restY = 0f
    }

    /** Finger travel in dp over [elapsedMs]; returns Mac points to move in x and y. */
    fun step(dxDp: Float, dyDp: Float, elapsedMs: Long): Pair<Int, Int> {
        val speed = hypot(dxDp, dyDp) / elapsedMs.coerceAtLeast(1)
        val t = ((speed - SLOW_SPEED) / (FAST_SPEED - SLOW_SPEED)).coerceIn(0f, 1f)
        val gain = slowGain + (fastGain - slowGain) * t
        restX += dxDp * gain
        restY += dyDp * gain
        val x = restX.toInt()
        val y = restY.toInt()
        restX -= x
        restY -= y
        return x to y
    }

    companion object {
        // dp per millisecond
        private const val SLOW_SPEED = 0.15f
        private const val FAST_SPEED = 1.5f

        fun forScroll() = TravelScaler(slowGain = 2f, fastGain = 7f)
        fun forPointer() = TravelScaler(slowGain = 2f, fastGain = 5.5f)

        fun scrollDelta(points: Int): Double = points / MAC_SCROLL_UNIT
    }
}

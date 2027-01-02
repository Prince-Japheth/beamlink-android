package com.beamlink.mobile.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelScalerTest {
    /** Drags [totalDp] down in [steps] equal moves, 16 ms apart, and returns the Mac points covered. */
    private fun scroll(totalDp: Float, steps: Int): Int {
        val scaler = TravelScaler.forScroll()
        return (1..steps).sumOf { scaler.step(0f, totalDp / steps, 16).second }
    }

    @Test
    fun slowDragIsPrecise() {
        assertEquals(200, scroll(totalDp = 100f, steps = 100))
    }

    @Test
    fun fastSwipeGoesFurtherButNotPagesAway() {
        val fast = scroll(totalDp = 150f, steps = 5)
        assertTrue("was $fast", fast in 900..1100)
    }

    @Test
    fun tinyMovesAddUpInsteadOfBeingRoundedUp() {
        val scaler = TravelScaler.forScroll()
        val moves = (1..10).map { scaler.step(0f, 0.1f, 16).second }
        assertEquals(0, moves.first())
        assertEquals(2, moves.sum(), 1)
    }

    private fun assertEquals(expected: Int, actual: Int, within: Int) =
        assertTrue("expected $expected±$within, was $actual", actual in expected - within..expected + within)

    @Test
    fun directionIsKept() {
        val (x, y) = TravelScaler.forPointer().step(-10f, 10f, 100)
        assertEquals(-20, x)
        assertEquals(20, y)
    }
}

package io.github.cssho.kledotron.ui

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FRAME_NANOS = 16_666_667L
private const val STEPS_PER_SECOND = 8f

class BarClockTest {
    /** 40 ミリ秒ごとにしか進まない、音声側の位置。 */
    private fun coarse(nanos: Long) = (nanos / 40_000_000L * 0.04f * STEPS_PER_SECOND).mod(STEPS_PER_BAR)

    private fun distance(from: Float, to: Float) = (to - from + 8f).mod(STEPS_PER_BAR) - 8f

    @Test
    fun movesEvenlyThoughTheAudioPositionIsCoarse() {
        val clock = BarClock()
        val even = STEPS_PER_SECOND * FRAME_NANOS / 1e9f
        for (i in 1L..1200L) {
            val before = clock.position
            clock.advance(i * FRAME_NANOS, coarse(i * FRAME_NANOS), STEPS_PER_SECOND)
            if (i > 120) {
                assertEquals(even, distance(before, clock.position), even * 0.2f)
                assertTrue(abs(distance(coarse(i * FRAME_NANOS), clock.position)) < 0.35f)
            }
        }
    }

    @Test
    fun jumpsAtOnceWhenTheSongRestarts() {
        val clock = BarClock()
        clock.advance(1_000_000_000L, 9f, STEPS_PER_SECOND)
        assertEquals(9f, clock.position, 1e-3f)
        clock.advance(1_016_000_000L, 0f, STEPS_PER_SECOND)
        assertEquals(0f, clock.position, 1e-3f)
    }
}

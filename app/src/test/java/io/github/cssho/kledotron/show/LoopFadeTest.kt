package io.github.cssho.kledotron.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LoopFadeTest {
    /** `loop_fade.rs` のテストと同じ値。 */
    @Test
    fun thePictureUsesTheSameCurveAsTheSound() {
        val expected = mapOf(-10f to 0.5f, 4f to 0.15625f, 8f to 0.5f, 108f to 0.5f, 136f to 0.5f, -1f to 0f, 126f to 0f, 60f to 1f)
        for ((step, share) in expected) assertEquals("$step", share, shareAt(step, 128f), 1e-6f)
    }

    @Test
    fun everyMotionReturnsAfterOneRound() {
        val flow = Flow()
        repeat(1000) { flow.advance(0.017f) }
        val before = flow.angle(0.7f)
        flow.startLoop(20.87f)
        assertEquals("つながったまま切り替わる", before, flow.angle(0.7f), 1e-4f)
        for (rate in listOf(0.07f, 0.5f, 0.9f, 1.5f, 2.2f, 40f)) {
            fun at(progress: Float) = flow.also { it.moveLoop(progress) }.let { sin(it.angle(rate)) to sin(it.cycles(rate) * 2 * PI.toFloat()) }
            val (start, end) = at(0.3f) to at(1.3f)
            assertEquals("$rate", start.first, end.first, 2e-3f)
            assertEquals("$rate", start.second, end.second, 2e-3f)
        }
        // 波紋の並びも、1 周で同じになる。
        val laps = listOf(0.3f, 1.3f).map { flow.moveLoop(it); flow.lapOf(0.5f, 0.2f) }
        assertEquals(laps[0], laps[1], 0f)
    }

    @Test
    fun sensedTurnsComeHomeAtBothEnds() {
        val wander = Wander(1f)
        val length = 128f
        var step = -40f
        var last = 0f
        while (step < length) {
            val share = shareAt(step, length)
            wander.advance(0.013f, share)
            val moved = wander.angle - last
            assertTrue("$step", abs(moved - Math.round(moved)) < 0.03f)
            last = wander.angle
            if (share == 0f) assertEquals("$step", 0f, wander.angle, 1e-5f)
            step += 0.1f
        }
    }

    @Test
    fun tooManyRoundsAreNotOffered() {
        assertEquals(listOf(1, 2, 4, 8), roundsFor(128, 6.13f, hasPicture = true)) // 1 周は約 21 秒。
        assertEquals(listOf(1, 2), roundsFor(320, 4f, hasPicture = true)) // 80 秒。
        assertEquals(listOf(1, 2, 4), roundsFor(320, 4f, hasPicture = false))
        assertEquals(listOf(1), roundsFor(320, 1f, hasPicture = true))
    }
}

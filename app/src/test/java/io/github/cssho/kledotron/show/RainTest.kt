package io.github.cssho.kledotron.show

import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.movementsInto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RainTest {
    private fun linesOf(amount: Float, force: Float): Int {
        val light = Light(6000)
        val stage = Stage().apply {
            rain = amount
            rainForce = force
        }
        var most = 0
        repeat(60) {
            stage.flow = 100f + it / 10f
            light.clear()
            rain(light, stage)
            most = maxOf(most, light.count)
        }
        return most
    }

    @Test
    fun itRainsOnlyWhenThePatchHasRain() = assertEquals(0, linesOf(0f, 1f))

    @Test
    fun strongerRainShowsMoreDropsWithinTheBudget() {
        val (weak, usual, strong) = listOf(-1f, 0f, 1f).map { linesOf(1f, it) }
        assertTrue("$weak $usual $strong", weak in 1 until usual && usual < strong && strong < 2500)
    }

    @Test
    fun movementsAreSummedPerDestination() {
        val connections = mapOf(
            Route("a", Destination.DRUM_DENSITY) to 0.5f,
            Route("b", Destination.DRUM_DENSITY) to -0.25f,
            Route("a", Destination.PAD_BRIGHTNESS) to 1f,
            Route("b", Destination.PAD_BRIGHTNESS) to 1f,
        )
        val sums = FloatArray(Destination.entries.size) { 9f }
        connections.movementsInto(sums) { 0.8f }
        assertEquals(0.2f, sums[Destination.DRUM_DENSITY.ordinal], 1e-6f)
        assertEquals(1f, sums[Destination.PAD_BRIGHTNESS.ordinal], 0f)
        assertEquals(0f, sums[Destination.TEMPO.ordinal], 0f)
    }
}

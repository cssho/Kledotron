package io.github.cssho.kledotron.show

import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.PatchLibrary
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Timbre
import io.github.cssho.kledotron.patch.movementsInto
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class RainTest {
    private fun dropsOf(amount: Float, force: Float): Int {
        val stage = Stage().apply {
            rain = amount
            rainForce = force
            flow.advance(100f)
        }
        var count = 0
        drops(stage) { place, other, age, strength ->
            assertTrue(listOf(place, other, age, strength).all { it in 0f..1f })
            count++
        }
        return count
    }

    @Test
    fun itRainsOnlyWhenThePatchHasRain() = assertEquals(0, dropsOf(0f, 1f))

    @Test
    fun strongerRainShowsMoreDrops() {
        val (weak, usual, strong) = listOf(-1f, 0f, 1f).map { dropsOf(1f, it) }
        assertTrue("$weak $usual $strong", weak in 1 until usual && usual < strong)
    }

    /** どのプリセットも、質感のどれかがはっきり違う。 */
    @Test
    fun presetsHaveDifferentTextures() {
        val textures = File("src/main/assets/presets").listFiles().orEmpty().associate {
            it.name to textureOf(Timbre.from(JSONObject(it.readText()).getJSONObject("sound").toString()))
        }
        assertEquals(PatchLibrary.PRESETS.size, textures.size)
        for ((name, a) in textures) for ((other, b) in textures) {
            if (name == other) continue
            val difference = listOf(
                a.calm - b.calm, a.weight - b.weight, a.softness - b.softness, a.tail - b.tail, a.linger - b.linger,
            ).maxOf(::abs)
            assertTrue("$name $a / $other $b", difference > 0.3f)
        }
        assertEquals(listOf("rain.json"), textures.filterValues { it.rain > 0f }.keys.toList())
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

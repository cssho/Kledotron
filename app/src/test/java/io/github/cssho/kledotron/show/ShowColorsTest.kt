package io.github.cssho.kledotron.show

import io.github.cssho.kledotron.patch.patchFromJson
import io.github.cssho.kledotron.patch.toJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class ShowColorsTest {
    private fun differs(a: Tint, b: Tint) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.25f

    @Test
    fun soundNeverLooksLikeTheEnvironmentOrTheFinger() {
        val presets = File("src/main/assets/presets").listFiles().orEmpty().map { file ->
            checkNotNull(patchFromJson(file.readText(), emptySet())?.color) { "${file.name} has no color" }
        }
        assertEquals("presets should be told apart", presets.size, presets.distinct().size)
        for (colors in presets.map { showColors(it, 0) } + (0 until 12).map { showColors(null, it) }) {
            for (tint in listOf(colors.main, colors.second)) {
                assertTrue(differs(tint, Tint.Environment) && differs(tint, Tint.User))
            }
        }
    }

    @Test
    fun aColorKeepsItsHue() {
        val main = showColors(0xA555FF, 0).main
        assertEquals(1f, main.blue, 0.01f)
        assertEquals(0xA5 / 255f, main.red, 0.01f)
        assertEquals(0x55 / 255f, main.green, 0.01f)
    }

    @Test
    fun theColorIsSavedAndOldPatchesHaveNone() {
        val json = """{"version":2,"name":"a","color":"#A555FF","sound":{},"connections":[]}"""
        val patch = checkNotNull(patchFromJson(json, emptySet()))
        assertEquals(0xA555FF, patch.color)
        assertEquals(patch, patchFromJson(patch.toJson(), emptySet()))
        for (broken in listOf("", """"color":"red",""", """"color":7,""")) {
            val old = """{"version":2,"name":"a",$broken"sound":{},"connections":[]}"""
            assertNull(checkNotNull(patchFromJson(old, emptySet())).color)
        }
    }
}

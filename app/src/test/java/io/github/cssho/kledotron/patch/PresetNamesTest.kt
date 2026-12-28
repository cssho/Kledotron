package io.github.cssho.kledotron.patch

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PresetNamesTest {
    private val names = File("src/main/assets/presets").listFiles().orEmpty().flatMap { file ->
        val json = JSONObject(file.readText())
        val macros = json.getJSONArray("macros")
        val samples = samplesOf(json.getJSONObject("sound").toString()).mapNotNull { it?.label }
        List(macros.length()) { macros.getJSONObject(it).getString("name") } + json.getString("name") + samples
    }.toSet()

    @Test
    fun everyPresetNameHasAnEnglishName() = assertEquals(names + BuiltInSample.entries.map { it.label }, ENGLISH_NAMES.keys)

    @Test
    fun songsKeepDifferentNames() {
        val songs = PatchLibrary.PRESETS.map {
            songName(JSONObject(File("src/main/assets/presets/$it.json").readText()).getString("name"))
        }
        assertEquals(songs.size, songs.toSet().size)
    }

    @Test
    fun onlyBuiltInNamesChangeAndOnlyOutsideJapanese() {
        assertEquals("Neon", localName("ネオン", "en"))
        assertEquals("ネオン", localName("ネオン", "ja"))
        assertEquals("わたしの曲", localName("わたしの曲", "en"))
    }
}

package io.github.cssho.kledotron.patch

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetNamesTest {
    /** 英語がない名前。 */
    private val missing = File("src/main/assets/presets").listFiles().orEmpty().flatMap { file ->
        val json = JSONObject(file.readText())
        val macros = json.getJSONArray("macros")
        val samples = samplesOf(json.getJSONObject("sound").toString()).mapNotNull { it?.label }
        val names = List(macros.length()) { macros.getJSONObject(it).getString("name") } + json.getString("name") + samples
        val info = checkNotNull(songInfo(file.readText())) { file.name }
        learnNames(info.english)
        names - info.english.keys - SAMPLE_NAMES.keys
    } + (BuiltInSample.entries.map { it.label } - SAMPLE_NAMES.keys)

    @Test
    fun everyPresetNameHasAnEnglishName() = assertEquals(emptyList<String>(), missing)

    @Test
    fun songsAreForAppsThatCanReceiveThem() {
        for (song in PatchLibrary.PRESETS) {
            val info = checkNotNull(songInfo(File("src/main/assets/presets/$song.json").readText())) { song }
            assertTrue(song, info.revision >= 1 && info.minApp >= 3)
        }
    }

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

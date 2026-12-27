package io.github.cssho.kledotron.patch

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun theoryOf(root: Int, scale: ScaleType) =
    Theory(100f, 0f, root, scale, Melody.SAFE, Variation.OFF, listOf(ChordStep(1)), Track.entries.associateWith { List(16) { REST } })

private fun rowOf(text: String) = text.map { it.toString() }

class TheoryTest {
    private val presets = PatchLibrary.PRESETS.map {
        JSONObject(File("src/main/assets/presets/$it.json").readText()).getJSONObject("sound").toString()
    }

    @Test
    fun variationIsLeftOutOfThePatchWhileItIsOff() {
        val theory = Theory.from("{}")
        assertEquals(Variation.OFF, theory.variation)
        val slight = theory.copy(variation = Variation.SLIGHT).applyTo("{}")
        assertEquals(Variation.SLIGHT, Theory.from(slight).variation)
        assertEquals("{}", Theory.from(slight).copy(variation = Variation.OFF).applyTo(slight))
    }

    @Test
    fun melodyIsSavedAndPatternsNotShownOnScreenAreKept() {
        val sound = """{"melody":"miyako","patterns":{"arp":"0 .","wobble":"4 . 2 ."}}"""
        val theory = Theory.from(sound)
        assertEquals(Melody.MIYAKO, theory.melody)
        val edited = theory.copy(melody = Melody.SAFE, tempo = 90f).applyTo(sound)
        assertEquals(Melody.SAFE, Theory.from(edited).melody)
        assertTrue("\"wobble\":\"4 . 2 .\"" in edited)
        assertEquals(Melody.SCALE, Theory.from(theory.copy(melody = Melody.SCALE).applyTo(sound)).melody)
    }

    @Test
    fun readingAndWritingBackChangesNothing() {
        for (sound in presets) {
            val theory = Theory.from(sound)
            assertEquals(sound, theory.applyTo(sound))
            assertFalse(theory.chords.any { theory.nameOf(it).contains('?') })
        }
    }

    @Test
    fun everyEditSurvivesAndTheRestIsUntouched() {
        for (sound in presets) {
            val edited = Theory(
                tempo = 133f,
                swing = 0.25f,
                root = 6,
                scale = ScaleType.HARMONIC_MINOR,
                melody = Melody.SCALE,
                variation = Variation.WIDE,
                chords = listOf(ChordStep(2, 5, 3), ChordStep(5, 4, 1, -1, Quality.HALF_DIMINISHED)),
                rows = mapOf(
                    Track.ARPEGGIO to listOf("0", REST, "3+", "-2", "2b"),
                    Track.BASS to listOf("0", "-", "~4b", REST),
                    Track.KICK to rowOf("X..x.o."),
                    Track.SNARE to rowOf("."),
                    Track.HAT to rowOf("ox".repeat(16)),
                    Track.CLAP to rowOf("....X"),
                    Track.OPEN_HAT to rowOf("..x."),
                    Track.COWBELL to rowOf("xo."),
                    Track.SAMPLE_1 to rowOf("x..o"),
                    Track.SAMPLE_2 to rowOf(".X."),
                ),
            )
            val written = edited.applyTo(sound)
            assertEquals(edited, Theory.from(written))
            val (before, after) = JSONObject(sound) to JSONObject(written)
            for (key in listOf("pad", "arp", "drums", "effects")) {
                assertEquals(before.getJSONObject(key).toString(), after.getJSONObject(key).toString())
            }
            // 元に戻せば、中身も元と同じになる。
            assertEquals(sorted(before), sorted(JSONObject(Theory.from(sound).applyTo(written))))
        }
    }

    @Test
    fun wellKnownEuclideanRhythms() {
        fun show(length: Int, hits: Int) = euclid(length, hits).joinToString("") { if (it) "X" else "." }
        assertEquals("X..X..X.", show(8, 3))
        assertEquals("X...X...X...X...", show(16, 4))
        for (length in 1..MAX_STEPS) {
            for (hits in 0..length) {
                val row = euclid(length, hits)
                assertEquals(hits, row.count { it })
                // 間隔の差は、最大でも 1 ステップ。
                val places = row.indices.filter { row[it] }
                val gaps = places.mapIndexed { i, p -> (places[(i + 1) % hits] - p).mod(length).let { if (it == 0) length else it } }
                if (hits > 0) assertTrue(gaps.max() - gaps.min() <= 1)
            }
        }
        // キューバの音楽の「シンキージョ」は、5 回を 8 ステップに並べて回したもの。
        assertTrue(rowOf("X.XX.XX.").euclidRotation() != null)
        assertEquals(null, rowOf("XXX.....").euclidRotation())
    }

    @Test
    fun spreadingKeepsTheOriginalSounds() {
        val original = "0 1 2 3".split(' ')
        val few = original.withHits(Track.ARPEGGIO, 2, original)
        assertEquals("0 . 1 .".split(' '), few)
        assertEquals(original, few.withHits(Track.ARPEGGIO, 4, original))
        assertEquals("0 . . 1 . .".split(' '), few.withLength(Track.ARPEGGIO, 6, original))
        assertEquals(". 0 . 1".split(' '), few.rotated(1))
        assertEquals(1, few.rotated(1).euclidRotation())
        assertEquals("X.X.", List(4) { REST }.withHits(Track.KICK, 2, List(4) { REST }).joinToString(""))
    }

    @Test
    fun handmadeRowsKeepTheirShapeWhenResized() {
        val original = rowOf("XX......x.......")
        val short = original.withLength(Track.SNARE, 15, original)
        assertEquals(original.take(15), short)
        assertEquals(original, rowOf("XX......x......").withLength(Track.SNARE, 16, original))
    }

    @Test
    fun tappingAStep() {
        var row = rowOf("....")
        val seen = (1..4).map { row = row.tapped(Track.HAT, 1, row); row[1] }
        assertEquals(listOf("x", "X", "o", REST), seen)
        val original = "5 . 6 .".split(' ')
        val rest = original.tapped(Track.ARPEGGIO, 2, original)
        assertEquals("5 . . .".split(' '), rest)
        assertEquals(original, rest.tapped(Track.ARPEGGIO, 2, original))
    }

    @Test
    fun chordNames() {
        fun names(root: Int, scale: ScaleType, tones: Int) =
            theoryOf(root, scale).let { t -> (1..7).map { t.nameOf(ChordStep(it, tones)) } }
        assertEquals(listOf("Am7", "Bm7♭5", "Cmaj7", "Dm7", "Em7", "Fmaj7", "G7"), names(9, ScaleType.AEOLIAN, 4))
        assertEquals(listOf("E♭", "Fm", "Gm", "A♭", "B♭", "Cm", "Ddim"), names(3, ScaleType.IONIAN, 3))
        assertEquals("F♯", rootName(6, ScaleType.AEOLIAN))
        assertEquals("D♭", rootName(1, ScaleType.IONIAN))
        val aMinor = theoryOf(9, ScaleType.AEOLIAN)
        assertEquals("E7", aMinor.nameOf(ChordStep(5, quality = Quality.SEVENTH)))
        assertEquals("B♭maj7", aMinor.nameOf(ChordStep(2, shift = -1, quality = Quality.MAJOR_SEVENTH)))
        for (root in 0..11) for (scale in ScaleType.entries) for (tones in 3..5) {
            assertFalse("$root $scale", names(root, scale, tones).any { '?' in it })
        }
    }

    @Test
    fun findingTheSoundingChord() {
        val theory = theoryOf(0, ScaleType.IONIAN).copy(chords = listOf(ChordStep(1, beats = 8), ChordStep(4)))
        assertEquals(listOf(0, 0, 1, 0), listOf(0, 31, 32, 48).map(theory::chordIndexAt))
    }

    @Test
    fun aLoopHoldsTheProgressionAndEveryRow() {
        val song = theoryOf(0, ScaleType.IONIAN).copy(chords = listOf(ChordStep(1, beats = 6), ChordStep(4, beats = 2)))
        assertEquals(32, song.loopSteps)
        // 打たない段の長さは、数えない。
        assertEquals(32, song.with(Track.HAT, List(15) { REST }).loopSteps)
        assertEquals(96, song.with(Track.HAT, List(12) { "x" }).loopSteps)
        // そろうまでが長すぎる時は、進行だけに合わせる。
        assertEquals(32, song.with(Track.HAT, List(31) { "x" }).loopSteps)
    }

    /** 項目の並び順によらずに比べるための形。 */
    private fun sorted(json: JSONObject): String =
        json.keys().asSequence().sorted().joinToString(",", "{", "}") { key ->
            val value = json.get(key)
            "$key:" + if (value is JSONObject) sorted(value) else value.toString()
        }
}

package io.github.cssho.kledotron.patch

import io.github.cssho.kledotron.sample.Pcm
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SOUND = """{"tempo":90,"patterns":{"kick":"x..."}}"""
private val CLAP = Sample("abc", "手拍子")

class SamplesTest {
    @Test
    fun aSampleIsAddedReplacedAndRemoved() {
        val added = withSample(SOUND, 1, CLAP, SampleShape(0.1f, 0.8f, 57.5f))
        assertEquals(listOf(null, CLAP), samplesOf(added))
        assertEquals("X", Theory.from(added).row(Track.SAMPLE_2).first())
        assertEquals(0.1f, Timbre.from(added)[TimbreItem.SAMPLE_2_START])
        assertEquals(0f, Timbre.from(added)[TimbreItem.SAMPLE_1_START])

        assertEquals(57.5f, Timbre.from(added)[TimbreItem.SAMPLE_2_ROOT])

        val edited = Timbre.edit(added, TimbreItem.SAMPLE_2_PITCH, -5f).let { withSampleMode(it, 1, SampleMode.SING) }
        val replaced = withSample(edited, 1, Sample("def", "声"), SampleShape(0f, 1f))
        assertEquals(Sample("def", "声", SampleMode.SING), samplesOf(replaced)[1])
        assertEquals(60f, Timbre.from(replaced)[TimbreItem.SAMPLE_2_ROOT])
        // 入れ替えても、鳴らし方は引き継ぐ。
        assertEquals(-5f, Timbre.from(replaced)[TimbreItem.SAMPLE_2_PITCH])
        assertEquals(1f, Timbre.from(replaced)[TimbreItem.SAMPLE_2_END])

        // 外したら、跡を残さない。
        val removed = JSONObject(withoutSample(replaced, 1))
        assertEquals(setOf("tempo", "patterns"), removed.keys().asSequence().toSet())
        assertEquals(setOf("kick"), removed.getJSONObject("patterns").keys().asSequence().toSet())
    }

    /** 同梱する曲が使う音は、必ず一緒に入れる。 */
    @Test
    fun presetSamplesAreBundled() {
        val names = PatchLibrary.PRESETS.flatMap { file ->
            val json = JSONObject(File("src/main/assets/presets/$file.json").readText())
            samplesOf(json.getJSONObject("sound").toString()).mapNotNull { it?.name }
        }
        assertEquals(setOf("choir", "shore", "scratch", "horn", "vinyl"), names.toSet())
        for (name in names) {
            val pcm = checkNotNull(Pcm.fromWav(File("src/main/assets/samples/$name.wav").readBytes()))
            assertTrue(name, pcm.seconds in 0.1f..8f && pcm.peaks(1)[0] > 0.5f)
        }
    }

    @Test
    fun removingOneKeepsTheOther() {
        val both = withSample(withSample(SOUND, 0, CLAP, SampleShape(0f, 1f)), 1, Sample("def", "声"), SampleShape(0f, 1f))
        assertEquals(listOf(null, "def"), samplesOf(withoutSample(both, 0)).map { it?.name })
        assertEquals(listOf("abc", null), samplesOf(withoutSample(both, 1)).map { it?.name })
        assertFalse("sample_1" in withoutSample(both, 0))
    }

    @Test
    fun anEdgeMovesInFineStepsAndNeverCrossesTheOther() {
        // 8 秒の音で 1 ミリ秒。
        val step = 0.001f / 8
        assertEquals(0.9f + step, movedEdge(0.9f + step, 0f, isStart = false), 0.00001f)
        assertEquals(0.49f, movedEdge(0.8f, 0.5f, isStart = true), 0.00001f)
        assertEquals(0.51f, movedEdge(0.2f, 0.5f, isStart = false), 0.00001f)
        assertEquals(0f, movedEdge(-1f, 0.5f, isStart = true), 0f)
        assertEquals(1f, movedEdge(2f, 0.5f, isStart = false), 0f)
    }

    @Test
    fun aBuiltInSoundBringsItsOwnSettings() {
        for (sample in BuiltInSample.entries) {
            val pcm = Pcm.fromWav(File("src/main/assets/samples/${sample.file}.wav").readBytes())!!
            assertTrue(sample.file, pcm.seconds in 0.1f..8f)
            val added = sample.addTo(SOUND, 0)
            assertEquals(Sample(sample.file, sample.label, sample.mode), samplesOf(added)[0])
        }
        val sung = Timbre.from(BuiltInSample.MUSIC_BOX.addTo(SOUND, 0))
        assertEquals(72f, sung[TimbreItem.SAMPLE_1_ROOT])
        assertEquals(0.45f, sung[TimbreItem.SAMPLE_1_LEVEL])
        // 入れ替えた時は、自分で決めた音量を変えない。
        val louder = Timbre.edit(BuiltInSample.CLAP.addTo(SOUND, 0), TimbreItem.SAMPLE_1_LEVEL, 0.9f)
        assertEquals(0.9f, Timbre.from(BuiltInSample.RAIN.addTo(louder, 0))[TimbreItem.SAMPLE_1_LEVEL])
    }
}

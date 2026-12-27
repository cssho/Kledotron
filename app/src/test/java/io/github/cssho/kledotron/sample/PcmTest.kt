package io.github.cssho.kledotron.sample

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RATE = 48_000

/** 1 秒の無音の中の、0.4〜0.6 秒だけに [level] の音がある。 */
private fun burst(level: Int, offset: Int = 0) = Pcm(
    ShortArray(RATE) {
        val tone = if (it in RATE * 4 / 10 until RATE * 6 / 10) level * sin(2 * PI * 440 * it / RATE) else 0.0
        (tone + offset).toInt().toShort()
    },
    RATE,
)

class PcmTest {
    @Test
    fun wavKeepsTheSound() {
        val pcm = burst(12_000)
        val read = checkNotNull(Pcm.fromWav(pcm.toWav()))
        assertEquals(RATE, read.rate)
        assertArrayEquals(pcm.samples, read.samples)
        assertNull(Pcm.fromWav(ByteArray(10)))
        assertNull(Pcm.fromWav(ByteArray(100)))
    }

    @Test
    fun quietAndLoudSoundsBecomeEquallyLoud() {
        val peaks = listOf(300, 3_000, 30_000).map { level -> checkNotNull(shape(burst(level, offset = 200))).pcm.peaks(1)[0] }
        assertTrue("$peaks", peaks.all { abs(it - peaks[0]) < 0.02f && it in 0.25f..0.96f })
    }

    @Test
    fun silenceAroundTheSoundIsNotUsed() {
        val shaped = checkNotNull(shape(burst(8_000)))
        assertEquals(0.39f, shaped.shape.start, 0.01f)
        assertEquals(0.72f, shaped.shape.end, 0.02f)
        assertNull(shape(Pcm(ShortArray(RATE), RATE)))
        assertNull(shape(Pcm(ShortArray(0), RATE)))
        // 全部が音なら、全部を使う。
        val full = checkNotNull(shape(Pcm(ShortArray(5) { 9_000.toShort() }.also { it[0] = -9_000 }, RATE)))
        assertEquals(0f to 1f, full.shape.start to full.shape.end)
    }

    @Test
    fun aLongSoundIsCutToWhatFits() {
        val pcm = Pcm(ShortArray(RATE * 20) { (it / RATE).toShort() }, RATE)
        val part = pcm.cut(RATE * 5)
        assertEquals(RATE * MAX_SAMPLE_SECONDS, part.samples.size)
        assertEquals(5, part.samples[0].toInt())
        assertEquals(RATE, pcm.cut(RATE * 19).samples.size)
        assertNotNull(pcm.cut(-5))
        assertEquals(3, Pcm(ShortArray(3) { 1 }, RATE).peaks(10).count { it > 0f })
    }

    @Test
    fun thePitchOfAVoiceIsFoundAndNoiseHasNone() {
        for (note in listOf(43f, 57.3f, 69f, 81f)) {
            // 声のように、倍音が基音より強い音。
            val hertz = 440 * 2.0.pow((note - 69) / 12.0)
            val voice = FloatArray(RATE) { i ->
                listOf(0.5, 1.0, 0.7, 0.4).withIndex().sumOf { (n, size) -> size * sin(2 * PI * hertz * (n + 1) * i / RATE) }.toFloat() * 0.2f
            }
            assertEquals(note, checkNotNull(pitchOf(voice, RATE)), 0.15f)
        }
        val random = Random(3)
        assertNull(pitchOf(FloatArray(RATE) { random.nextFloat() - 0.5f }, RATE))
        assertNull(pitchOf(FloatArray(100), RATE))
    }
}

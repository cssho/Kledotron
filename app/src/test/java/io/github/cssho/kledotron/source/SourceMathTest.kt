package io.github.cssho.kledotron.source

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceMathTest {
    /**
     * 重力センサーは「上」の向きを端末の軸で返す。画面に対して同じ姿勢なら、
     * 画面の回転にかかわらず同じ値になることを確かめる。
     */
    @Test
    fun tiltFollowsTheScreenInEveryRotation() {
        val (right, forward) = 3f to 5f
        // 画面の軸での「上」を (-right, forward) として、端末の軸に直したもの。
        val deviceAxes = mapOf(
            Surface.ROTATION_0 to (-right to forward),
            Surface.ROTATION_90 to (forward to right),
            Surface.ROTATION_180 to (right to -forward),
            Surface.ROTATION_270 to (-forward to -right),
        )
        for ((rotation, v) in deviceAxes) {
            assertEquals("side $rotation", right / 9.81f, tiltSideways(v.first, v.second, rotation), 1e-5f)
            assertEquals("forward $rotation", forward / 9.81f, tiltForward(v.first, v.second, rotation), 1e-5f)
        }
    }

    @Test
    fun loadSkipsUnavailableValues() {
        assertEquals(0.5f, averageOfAvailable(listOf(0.2f, null, 0.8f))!!, 1e-6f)
        assertNull(averageOfAvailable(listOf(null, null)))
    }

    @Test
    fun restingSourcesDoNotMoveTheSound() {
        assertEquals(listOf(-1f, 0f, 1f), listOf(0f, 0.5f, 1f).map { contributionOf(it, restsAtCenter = true) })
        assertEquals(listOf(0f, 0.5f, 1f), listOf(0f, 0.5f, 1f).map { contributionOf(it, restsAtCenter = false) })
    }

    @Test
    fun wifiChordIsOrderedByStrength() {
        assertEquals(listOf(1f, 1f, 0.2f), chordLevels(listOf(-95, -30, -35)).toList())
        assertEquals(0, chordLevels(emptyList()).size)
    }

    @Test
    fun magnitudeOfVector() {
        assertEquals(7f, magnitude(floatArrayOf(2f, 3f, 6f)), 1e-5f)
    }
}

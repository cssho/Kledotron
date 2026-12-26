package io.github.cssho.kledotron.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatGridTest {
    @Test
    fun aLineReachesTheFrontExactlyOnTheBeat() {
        for (beat in 0..3) {
            val front = beatLines(beat * 4f).first()
            assertEquals(1f, front.y, 1e-4f)
            assertEquals(beat == 0, front.isBarStart)
        }
    }

    @Test
    fun linesMoveSmoothlyTowardTheFrontAcrossTheBarEnd() {
        var previous = beatLines(0f).map { it.y }
        for (i in 1..320) {
            val lines = beatLines((i * 0.05f).mod(16f)).map { it.y }
            assertTrue(lines.all { it in 0f..1.0001f })
            assertEquals(lines.sortedDescending(), lines)
            // 手前へ抜けた線の分だけ、番号がずれる。
            val shift = if (lines[0] < previous[0] - 1e-4f) 1 else 0
            for (k in 0 until lines.size - shift) {
                assertTrue("$i", lines[k] - previous[k + shift] in -1e-4f..0.1f)
            }
            previous = lines
        }
    }
}

package io.github.cssho.kledotron.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val SECOND = 1_000_000_000L

class BarGridTest {
    private val grid = BarGrid()
    private var nanos = 5 * SECOND
    private var position = 3.0

    /** 1 秒に [pace] ステップの速さで [seconds] 秒演奏する。 */
    private fun play(seconds: Double, pace: Float) {
        repeat((seconds * 100).toInt()) {
            grid.mark(nanos, (position % 16).toFloat(), pace)
            nanos += SECOND / 100
            position += pace / 100.0
        }
    }

    private fun assertNear(expected: Long, actual: Long) =
        assertTrue("${(actual - expected) / 1e6} ms", abs(actual - expected) < 2_000_000)

    @Test
    fun barsStartWhenTheMusicDoes() {
        play(4.0, 8f)
        // 3 ステップ目から始めたので、最初の小節の頭は 13 ステップ後。1 小節は 2 秒。
        val first = 5 * SECOND + 13 * SECOND / 8
        assertNear(first + 2 * SECOND, grid.timeOf(grid.barAfter(first + SECOND)))
        assertEquals(grid.barAfter(first + SECOND) + 1, grid.barAfter(first + 3 * SECOND))
    }

    @Test
    fun theEndFollowsTheTempo() {
        play(1.0, 8f)
        val end = grid.barAfter(nanos) + 4
        play(1.0, 6f)
        val left = end * 16 - position
        assertNear(nanos + (left / 6 * 1e9).toLong(), grid.timeOf(end))
    }

    @Test
    fun aLoopStartsWhereTheSongReturnsToItsBeginning() {
        play(4.0, 8f)
        // 届くのは小節の中の位置だけ。音は、聞こえるより少し先まで作られている。
        for (bars in listOf(0, 2, 7)) for (ahead in listOf(0.0, 0.3, 5.0)) {
            val song = position + bars * 16
            for (period in listOf(16, 20, 64)) {
                val start = grid.loopAfter(nanos, nanos, (song + ahead).toInt(), period)
                val wait = (period - song % period) % period
                assertNear(nanos + (wait / 8 * 1e9).toLong(), grid.timeOfStep(start))
            }
        }
    }

    @Test
    fun lengthsAreRoundedToWholeBars() {
        play(1.0, 7f) // 1 小節は約 2.29 秒。
        assertEquals(listOf(7, 13, 26), listOf(15f, 30f, 60f).map(grid::barsIn))
        assertEquals(1, grid.barsIn(0.1f))
    }

    @Test
    fun aStoppedMusicHasNoBars() {
        assertFalse(grid.isRunning(nanos))
        play(1.0, 8f)
        assertTrue(grid.isRunning(nanos))
        repeat(100) { grid.mark(nanos + it * SECOND / 100, (position % 16).toFloat(), 8f) }
        assertFalse(grid.isRunning(nanos + SECOND))
    }
}

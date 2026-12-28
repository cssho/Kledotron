package io.github.cssho.kledotron.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizerTest {
    private fun Normalizer.hold(raw: Float, seconds: Float, step: Float = 0.02f): Float {
        repeat((seconds / step).toInt()) { update(raw, step) }
        return value
    }

    @Test
    fun recentMinimumAndMaximumMapToZeroAndOne() {
        // 最小幅は、最初の値の前後に余白を作る。ここでは無視できる大きさにする。
        val n = Normalizer(minSpan = 0.1f, shrinkSeconds = 1000f, slewSeconds = 0.05f)
        n.hold(10f, 1f)
        assertEquals(1f, n.hold(30f, 1f), 0.01f)
        assertEquals(0f, n.hold(10f, 1f), 0.01f)
        assertEquals(0.5f, n.hold(20f, 1f), 0.01f)
    }

    @Test
    fun rangeShrinksTowardRecentValues() {
        val n = Normalizer(minSpan = 1f, shrinkSeconds = 5f, slewSeconds = 0.05f)
        n.hold(0f, 1f)
        n.hold(100f, 1f)
        // 大きな値が過去のものになると、小さな変化でも端まで動くようになる。
        repeat(30) { n.hold(0f, 0.5f); n.hold(4f, 0.5f) }
        assertTrue(n.value > 0.9f)
        assertTrue(n.hold(0f, 0.5f) < 0.1f)
    }

    @Test
    fun noiseIsNotAmplifiedWhileAtRest() {
        val n = Normalizer(minSpan = 1f, shrinkSeconds = 5f, slewSeconds = 0.001f)
        var min = 1f
        var max = 0f
        repeat(5000) {
            val v = n.update(if (it % 2 == 0) 0.01f else -0.01f, 0.02f)
            min = minOf(min, v)
            max = maxOf(max, v)
        }
        assertTrue("$min..$max", max - min < 0.05f)
    }

    @Test
    fun restingAtTheLowerBoundReadsZero() {
        val n = Normalizer(minSpan = 3f, shrinkSeconds = 5f, slewSeconds = 0.05f, bounds = 0f..100f)
        assertEquals(0f, n.hold(0f, 10f), 0.001f)
    }

    /** 近接センサーの実機での値。AQUOS R9 Pro は 5 と 0、Yoga Tab 11 は 32769 と 32768。 */
    @Test
    fun proximityRestsAtZeroAndRisesWhenNear() {
        for ((far, near) in listOf(5f to 0f, 32769f to 32768f)) {
            val n = Normalizer(minSpan = 1f, shrinkSeconds = 3600f, slewSeconds = 0.1f, restsAtLow = true)
            assertEquals(0f, n.hold(-far, 600f), 0.01f)
            assertEquals(1f, n.hold(-near, 1f), 0.01f)
            assertEquals(0f, n.hold(-far, 1f), 0.01f)
        }
    }

    @Test
    fun slewLimitsSuddenJumps() {
        val n = Normalizer(minSpan = 1f, shrinkSeconds = 1000f, slewSeconds = 0.5f, bounds = 0f..1f)
        n.hold(0f, 5f)
        assertTrue(n.update(1f, 0.02f) < 0.05f)
        assertTrue(n.hold(1f, 3f) > 0.95f)
    }

    @Test
    fun updateIntervalDoesNotChangeTheSpeed() {
        fun after(step: Float) = Normalizer(1f, 20f, 0.5f, 0f..1f).run {
            update(0f, 0f)
            hold(1f, 0.4f, step)
        }
        assertEquals(after(0.01f), after(0.1f), 0.01f)
    }

    @Test
    fun invalidValuesAreIgnoredAndOutputStaysInRange() {
        val n = Normalizer(1f, 1f, 0.1f)
        val before = n.hold(5f, 1f)
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(before, n.update(bad, 0.02f), 0f)
        }
        for (raw in listOf(1e9f, -1e9f, 0f, 3f)) assertTrue(n.update(raw, 0.02f) in 0f..1f)
    }

    @Test
    fun aFixedCenterStaysNeutralAfterMovingToOneSideOnly() {
        for (side in listOf(0f, 1f)) {
            val normalizer = Normalizer(minSpan = 0.5f, shrinkSeconds = 300f, slewSeconds = 0.03f, bounds = 0f..1f)
            normalizer.center = 0.5f
            repeat(100) { normalizer.update(0.5f, 0.02f) }
            repeat(100) { normalizer.update(side, 0.02f) }
            assertEquals(side, normalizer.value, 0.01f)
            repeat(100) { normalizer.update(0.5f, 0.02f) }
            assertEquals(0.5f, normalizer.value, 0.001f)
        }
    }
}

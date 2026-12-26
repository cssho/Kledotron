package io.github.cssho.kledotron.source

import android.os.Handler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceTest {
    private class FakeSource : Source(
        "fake",
        0,
        Origin.ENVIRONMENT,
        Normalizer(minSpan = 1f, shrinkSeconds = 60f, slewSeconds = 0.01f, bounds = 0f..10f),
    ) {
        override fun start(handler: Handler) = Unit

        override fun stop() = Unit

        fun send(value: Float) {
            report(value)
            tick(0.1f)
        }
    }

    private val source = FakeSource()

    @Test
    fun anUnusedSourceMovesNothing() {
        source.send(0f)
        source.send(5f)
        assertTrue(source.contribution > 0.5f)
        source.isUsed = false
        assertEquals(0f, source.contribution, 0f)
    }

    @Test
    fun onlyAClearChangeCountsAsAReaction() {
        source.beginCheck(isRunning = false)
        assertFalse(source.hasReacted)
        source.send(5f)
        source.send(5.1f)
        assertFalse(source.hasReacted)
        source.send(4.7f)
        assertTrue(source.hasReacted)
    }

    /** 近接のように、変わった時にだけ値が来るセンサーは、前から分かっている値と比べる。 */
    @Test
    fun aRunningSourceIsComparedWithItsLastValue() {
        source.send(5f)
        source.beginCheck(isRunning = true)
        source.send(0f)
        assertTrue(source.hasReacted)

        source.beginCheck(isRunning = false)
        source.send(5f)
        assertFalse(source.hasReacted)
    }
}

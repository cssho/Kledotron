package io.github.cssho.kledotron.show

import org.junit.Assert.assertEquals
import org.junit.Test

class LoopStepsTest {
    @Test
    fun aTakeHoldsWholeRoundsAndAtLeastOne() {
        // 1 周 64 ステップで 8 秒。
        assertEquals(listOf(128, 256, 512), listOf(Take.SHORT, Take.MIDDLE, Take.LONG).map { loopStepsFor(it, 64, 8f) })
        assertEquals(320, loopStepsFor(Take.SHORT, 320, 8f))
    }
}

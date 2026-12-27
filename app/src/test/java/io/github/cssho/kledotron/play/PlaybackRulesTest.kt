package io.github.cssho.kledotron.play

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRulesTest {
    private var continues = true
    private val rules = PlaybackRules { continues }.apply {
        show()
        play()
    }

    @Test
    fun leavingKeepsPlayingOnlyWhenSet() {
        rules.leave()
        assertTrue(rules.plays && rules.reads)
        continues = false
        assertFalse(rules.plays || rules.reads)
        rules.show()
        assertTrue(rules.plays)
    }

    @Test
    fun stoppedByHandStaysStopped() {
        rules.leave()
        rules.stop()
        assertFalse(rules.reads)
        rules.show()
        assertTrue(rules.reads)
        assertFalse(rules.plays)
    }

    @Test
    fun aCallPausesAndReturns() {
        rules.leave()
        rules.interrupt()
        assertFalse(rules.plays)
        rules.endInterruption()
        assertTrue(rules.plays)
    }

    @Test
    fun stoppingDuringACallDoesNotReturn() {
        rules.interrupt()
        rules.stop()
        rules.endInterruption()
        assertFalse(rules.plays)
        // 止まっている時の電話は、次に鳴らす時に残らない。
        rules.interrupt()
        rules.play()
        assertTrue(rules.plays)
    }

    @Test
    fun aCallDoesNotStartSoundAway() {
        continues = false
        rules.interrupt()
        rules.leave()
        rules.endInterruption()
        assertFalse(rules.plays)
        rules.show()
        assertTrue(rules.plays)
    }

    @Test
    fun otherMusicStopsUnlessItMayBeOurMidiTarget() {
        rules.yieldToOther(sendsToApp = true)
        assertTrue(rules.plays)
        rules.yieldToOther(sendsToApp = false)
        assertFalse(rules.plays || rules.wantsSound)
    }

    @Test
    fun losingPhonesStopsOnlyAway() {
        rules.losePhones()
        assertTrue(rules.plays)
        rules.leave()
        rules.losePhones()
        assertFalse(rules.wantsSound)
    }
}

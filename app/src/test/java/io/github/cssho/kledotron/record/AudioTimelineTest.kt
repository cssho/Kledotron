package io.github.cssho.kledotron.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RATE = 48_000
private const val START = 1_000_000_000_000L
private const val FOREVER = Long.MAX_VALUE / RATE / 4

class AudioTimelineTest {
    private val timeline = AudioTimeline(START, RATE)

    private fun nanosAt(frame: Long) = START + frame * 1_000_000_000L / RATE + 1

    /** 置いた分だけ進める。 */
    private fun put(frame: Long, count: Int, end: Long = FOREVER): Placement =
        timeline.place(nanosAt(frame), count, end).also { timeline.frames += it.silence + it.count }

    @Test
    fun soundBeforeTheStartIsCutOff() {
        assertEquals(Placement(0, 480, 0), put(-1000, 480))
        assertEquals(Placement(0, 100, 380), put(-100, 480))
        assertEquals(Placement(0, 0, 480), put(380, 480))
    }

    @Test
    fun aLateFirstSoundIsPrecededBySilence() {
        assertEquals(Placement(5000, 0, 480), put(5000, 480))
    }

    @Test
    fun smallWobblesDoNotCutTheSound() {
        put(0, 480)
        for (i in 1L..100) assertEquals(Placement(0, 0, 480), put(i * 480 + if (i % 2 == 0L) 90 else -90, 480))
    }

    @Test
    fun aBreakIsFilledSoThatLaterSoundStaysInPlace() {
        put(0, 480)
        assertEquals(Placement(48_000 - 480, 0, 480), put(48_000, 480))
        assertEquals(48_480L, timeline.frames)
    }

    @Test
    fun soundStopsAtTheEnd() {
        val end = nanosAt(700)
        put(0, 480, end)
        assertEquals(Placement(0, 0, 220), put(480, 480, end))
        assertTrue(timeline.isOver(end))
        assertEquals(Placement(0, 0, 0), timeline.place(nanosAt(960), 480, end))
    }

    @Test
    fun withoutAnySoundItStillReachesTheEnd() {
        val end = nanosAt(RATE * 3L)
        assertEquals(0, timeline.missingAt(nanosAt(RATE / 2L), end))
        var now = 0L
        while (!timeline.isOver(end)) {
            timeline.frames += timeline.missingAt(nanosAt(now), end)
            now += 480
            assertTrue("never ends", now < RATE * 10L)
        }
        assertEquals(RATE * 3L, timeline.frames)
    }

    @Test
    fun framesAndTimesAgree() {
        val timeline = AudioTimeline(START, 44_100)
        for (frame in 0L..3_000_000L step 997) {
            assertEquals(frame, timeline.positionOf(timeline.nanosOf(frame)))
            assertEquals(frame - 1, timeline.positionOf(timeline.nanosOf(frame) - 1))
        }
    }
}

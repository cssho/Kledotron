package io.github.cssho.kledotron.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECOND = 1_000_000_000L

class ShowStateTest {
    private val state = ShowState()

    private fun message(status: Int, note: Int, velocity: Int) = status or (note shl 8) or (velocity shl 16)

    private fun strikesAt(voice: Voice, nanos: Long): List<Pair<Int, Float>> = buildList {
        state.eachWithEchoes(voice, nanos, 1f) { strike, age, _ -> add(strike.note to age) }
    }

    @Test
    fun aNoteIsSeenOnlyAfterItIsHeard() {
        state.onNote(5 * SECOND, message(0x91, 60, 100))
        assertEquals(emptyList<Pair<Int, Float>>(), strikesAt(Voice.ARPEGGIO, 5 * SECOND - 1))
        assertEquals(listOf(60 to 0.5f), strikesAt(Voice.ARPEGGIO, 5 * SECOND + SECOND / 2))
        assertEquals(emptyList<Pair<Int, Float>>(), strikesAt(Voice.ARPEGGIO, 7 * SECOND))
    }

    @Test
    fun drumsAreToldApart() {
        for (note in listOf(36, 38, 42)) state.onNote(SECOND, message(0x99, note, 100))
        for ((voice, note) in listOf(Voice.KICK to 36, Voice.SNARE to 38, Voice.HAT to 42)) {
            assertEquals(listOf(note), strikesAt(voice, SECOND).map { it.first })
        }
    }

    @Test
    fun echoesFollowTheDelay() {
        state.echo = Echo(seconds = 0.5f, feedback = 0.5f, send = 0.4f)
        state.onNote(0, message(0x91, 60, 100))
        val strengths = buildList {
            state.eachWithEchoes(Voice.ARPEGGIO, SECOND, 0.3f) { _, age, strength -> add(age to strength) }
        }
        assertEquals(listOf(0f to 0.2f), strengths)
    }

    @Test
    fun theChordTakesTheShapeOfItsIntervals() {
        for (note in listOf(45, 60, 64)) state.onNote(SECOND, message(0x90, note, 100))
        for (i in 0..300) state.advance(i * SECOND / 60)
        assertEquals(9f, state.root, 0.01f)
        assertEquals(1f, state.padLevel, 0.01f)
        assertEquals(listOf(0, 3, 7), state.chord.indices.filter { state.chord[it] > 0.9f })

        state.onNote(6 * SECOND, 0xFF)
        for (i in 300..900) state.advance(i * SECOND / 60)
        assertTrue(state.padLevel < 0.01f)
        assertTrue("the last shape should remain", state.chord[3] > 0.9f)
    }

    @Test
    fun moreNotesThanItHoldsKeepsTheNewest() {
        for (i in 0 until 5000) state.onNote(i * SECOND, message(0x91, i % 128, 100))
        assertEquals(listOf(4999 % 128), strikesAt(Voice.ARPEGGIO, 4999 * SECOND + SECOND / 2).map { it.first })
    }
}

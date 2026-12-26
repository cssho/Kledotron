package io.github.cssho.kledotron.midi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldNotesTest {
    private fun message(status: Int, note: Int, velocity: Int) = status or (note shl 8) or (velocity shl 16)

    @Test
    fun onlyNotesThatAreStillOnAreReleased() {
        val held = HeldNotes()
        held.track(message(0x90, 60, 100))
        held.track(message(0x91, 60, 100))
        held.track(message(0x99, 127, 1))
        assertTrue(held.track(message(0x80, 60, 0)))
        assertFalse(held.track(message(0x80, 60, 0)))
        assertEquals(listOf(message(0x81, 60, 0), message(0x89, 127, 0)), held.releases())
        held.releases().forEach { held.track(it) }
        assertTrue(held.isEmpty)
    }
}

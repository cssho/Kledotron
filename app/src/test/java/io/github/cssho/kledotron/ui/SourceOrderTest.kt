package io.github.cssho.kledotron.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceOrderTest {
    @Test
    fun connectedSourcesFollowThePortsAndTouchComesLast() {
        val places = mapOf("touch" to 0.0, "tilt" to 3.0, "light" to 1.0)
        assertEquals(listOf("light", "tilt", "touch"), automaticOrder(listOf("touch", "tilt", "cpu", "light"), places, setOf("touch")))
    }

    @Test
    fun connectedSourcesAreNeverHidden() {
        val order = presentOrder(listOf("cpu", "gone", "tilt"), listOf("tilt", "light", "cpu", "wifi"), setOf("light", "gone"))
        assertEquals(listOf("cpu", "tilt", "light"), order)
    }

    @Test
    fun movedItemTakesThePlace() {
        val items = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), items.moved("a", 2))
        assertEquals(listOf("d", "a", "b", "c"), items.moved("d", 0))
        assertEquals(listOf("a", "c", "d", "b"), items.moved("b", 9))
        assertEquals(items, items.moved("x", 1))
    }
}

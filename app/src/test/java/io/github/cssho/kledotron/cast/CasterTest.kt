package io.github.cssho.kledotron.cast

import org.junit.Assert.assertEquals
import org.junit.Test

class CasterTest {
    private fun order(shown: List<String>, vararg found: String) =
        inShownOrder(shown, found.map { CastDevice(it, "name $it", isOn = false) }).map { it.id }

    @Test
    fun devicesFoundLaterAreAddedBelow() {
        assertEquals(listOf("b", "d"), order(emptyList(), "d", "b"))
        assertEquals(listOf("b", "d", "a", "c"), order(listOf("b", "d"), "c", "d", "a", "b"))
    }

    @Test
    fun lostDevicesLeaveTheRestInOrder() = assertEquals(listOf("d", "a"), order(listOf("d", "b", "a"), "a", "d"))
}

package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WiringTest {
    private val ports = mapOf(
        Section.PAD to Rect(0f, 100f, 90f, 140f),
        Section.DRUMS to Rect(100f, 100f, 190f, 140f),
    )

    @Test
    fun `releasing on a port picks it`() {
        assertEquals(Section.PAD, portNear(Offset(45f, 120f), ports, 20f))
        assertEquals(Section.DRUMS, portNear(Offset(145f, 120f), ports, 20f))
    }

    @Test
    fun `between two ports the closer one wins`() {
        assertEquals(Section.PAD, portNear(Offset(93f, 120f), ports, 20f))
        assertEquals(Section.DRUMS, portNear(Offset(97f, 120f), ports, 20f))
    }

    @Test
    fun `a release just outside still counts but a far one does not`() {
        assertEquals(Section.DRUMS, portNear(Offset(205f, 155f), ports, 20f))
        assertNull(portNear(Offset(145f, 200f), ports, 20f))
        assertNull(portNear(Offset(300f, 120f), ports, 20f))
        assertNull(portNear(Offset(145f, 20f), ports, 20f))
    }

    @Test
    fun `tapping near a line picks the nearest one`() {
        val pad = Link("light", Section.PAD)
        val drums = Link("shake", Section.DRUMS)
        val routes = listOf(
            LineRoute(listOf(Offset(10f, 0f), Offset(10f, 100f)), pad, Origin.ENVIRONMENT),
            LineRoute(listOf(Offset(30f, 0f), Offset(30f, 100f)), drums, Origin.USER),
        )
        assertEquals(pad, linkNear(Offset(15f, 50f), routes, 16f))
        assertEquals(drums, linkNear(Offset(26f, 50f), routes, 16f))
        assertNull(linkNear(Offset(80f, 50f), routes, 16f))
        assertNull(linkNear(Offset(10f, 150f), routes, 16f))
    }

    @Test
    fun `every part has a first effect of its own`() {
        for (section in Section.entries) assertEquals(section, firstDestination(section).section)
    }
}

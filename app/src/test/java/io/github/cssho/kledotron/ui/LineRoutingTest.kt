package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineRoutingTest {
    private val ports = Section.entries.associateWith { Rect(it.ordinal * 100f, 500f, it.ordinal * 100f + 90f, 530f) }
    private val starts = listOf(
        LineStart("a", Offset(80f, 50f), 200f, listOf(Section.PAD, Section.GLOBAL)),
        LineStart("b", Offset(80f, 150f), 200f, listOf(Section.PAD)),
        LineStart("c", Offset(280f, 50f), 390f, listOf(Section.DRUMS, Section.PAD)),
    )
    private val routes = routeToPorts(starts, ports, 420f..480f, laneWidth = 14f, spacing = 3f, corner = 5f)

    @Test
    fun everyBranchContinuesTheTrunkAndEndsInItsPort() {
        assertEquals(starts.associate { it.sourceId to it.sections.toSet() }, routes.associate { it.sourceId to it.branches.keys })
        for (route in routes) {
            assertEquals(starts.first { it.sourceId == route.sourceId }.from, route.trunk.first())
            for ((section, points) in route.branches) {
                assertEquals(route.trunk.last(), points.first())
                val port = ports.getValue(section)
                assertEquals(port.top, points.last().y, 1e-3f)
                assertTrue(points.last().x > port.left && points.last().x < port.right)
            }
        }
    }

    @Test
    fun linesDoNotShareTheSamePlace() {
        val ends = routes.map { it.trunk.last() }
        assertEquals(3, ends.map { it.x }.distinct().size)
        assertEquals(3, ends.map { it.y }.distinct().size)
        assertTrue(ends.all { it.y in 420f..480f })
        assertEquals(3, routes.map { it.branches.getValue(Section.PAD).last().x }.distinct().size)
        // 下のソースの幹は、上のソースの幹より左を通る。
        assertTrue(routes.first { it.sourceId == "b" }.trunk.last().x < routes.first { it.sourceId == "a" }.trunk.last().x)
    }

    @Test
    fun cornersAreCutWithoutMovingTheEnds() {
        val points = cutCorners(listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 4f)), 5f)
        assertEquals(listOf(Offset(0f, 0f), Offset(98f, 0f), Offset(100f, 2f), Offset(100f, 4f)), points)
        // 長さのない区間があっても壊れない。
        val same = cutCorners(listOf(Offset(1f, 1f), Offset(1f, 1f), Offset(5f, 1f)), 5f)
        assertTrue(same.all { it.x.isFinite() && it.y.isFinite() })
    }
}

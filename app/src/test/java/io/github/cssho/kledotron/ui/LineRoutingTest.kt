package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineRoutingTest {
    private val ports = Section.entries.associateWith { Rect(it.ordinal * 100f, 500f, it.ordinal * 100f + 90f, 530f) }
    private val starts = listOf(
        LineStart("a", Origin.USER, Offset(80f, 50f), 200f, listOf(Section.PAD, Section.GLOBAL)),
        LineStart("b", Origin.USER, Offset(80f, 150f), 200f, listOf(Section.PAD)),
        LineStart("c", Origin.ENVIRONMENT, Offset(80f, 250f), 200f, listOf(Section.DRUMS)),
        LineStart("d", Origin.USER, Offset(280f, 50f), 390f, listOf(Section.DRUMS, Section.PAD)),
    )
    private val layout = routeToPorts(starts, ports, 420f..480f, spacing = 5f, corner = 5f)
    private val links = starts.flatMap { start -> start.sections.map { Link(start.sourceId, it) } }

    @Test
    fun everyLinkCanBeFollowedFromItsSourceToItsPort() {
        for (link in links) {
            var at = starts.first { it.sourceId == link.sourceId }.from
            val remaining = layout.routes.filter { link in it.links }.toMutableList()
            while (remaining.isNotEmpty()) {
                val next = remaining.first { (it.points.first() - at).getDistance() < 1e-3f }
                remaining -= next
                at = next.points.last()
            }
            val port = ports.getValue(link.section)
            assertEquals(port.center.x, at.x, 1e-3f)
            assertEquals(port.top, at.y, 1e-3f)
        }
    }

    @Test
    fun linesAreBundled() {
        val merged = layout.routes.filter { it.origin == null }
        // 横に渡る線は、受け口ごとに 1 つの高さ。使っていない受け口には引かない。
        assertEquals(3, merged.map { it.points.first().y }.distinct().size)
        assertTrue(merged.all { it.points.first().y in 420f..480f })
        // 縦の線は、すき間と色ごとに 1 本。
        val lanes = layout.routes.filter { it.origin != null }.map { it.points.last().x }.distinct()
        assertEquals(setOf(197.5f, 202.5f, 390f), lanes.toSet())
        // 同じすき間の a と b は、パッドへの同じ点でつながる。
        assertEquals(5, layout.joints.size)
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

package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineRoutingTest {
    private val ports = Section.entries.associateWith { Rect(it.ordinal * 100f, 0f, it.ordinal * 100f + 90f, 30f) }

    private fun start(id: String, x: Float, vararg sections: Section, y: Float = 100f) =
        LineStart(id, Origin.USER, Offset(x, y), sections.toList())

    private fun route(vararg starts: LineStart) = routeToPorts(starts.toList(), ports, 40f..90f, spacing = 12f, corner = 5f)

    /** 縦か横の区間だけを比べる。角を落とした斜めの所は短いので、見なくてよい。 */
    private fun crosses(a: LineRoute, b: LineRoute): Boolean {
        fun across(p: LineRoute, q: LineRoute) = p.points.zipWithNext().filter { (s, e) -> s.y == e.y }.any { (s, e) ->
            q.points.zipWithNext().filter { (t, u) -> t.x == u.x }.any { (t, u) ->
                t.x > minOf(s.x, e.x) && t.x < maxOf(s.x, e.x) && s.y > minOf(t.y, u.y) && s.y < maxOf(t.y, u.y)
            }
        }
        return across(a, b) || across(b, a)
    }

    @Test
    fun everyLinkRunsFromItsSourceToItsPort() {
        val starts = listOf(start("a", 20f, Section.PAD, Section.GLOBAL), start("b", 300f, Section.DRUMS), start("c", 245f, Section.DRUMS))
        val routes = route(*starts.toTypedArray())
        assertEquals(4, routes.size)
        for (route in routes) {
            assertEquals(starts.first { it.sourceId == route.link.sourceId }.from, route.points.first())
            val port = ports.getValue(route.link.section)
            assertEquals(port.bottom, route.points.last().y, 1e-3f)
            assertTrue(route.points.last().x in port.left..port.right)
        }
    }

    @Test
    fun linesDoNotCrossWhenSourcesFollowThePorts() {
        // 右へ渡る線と左へ渡る線の両方が、何本も重なる並び。
        val right = route(
            start("a", 10f, Section.DRUMS),
            start("b", 60f, Section.DRUMS, y = 160f),
            start("c", 110f, Section.DRUMS),
            start("d", 160f, Section.BASS, y = 160f),
            start("e", 210f, Section.GLOBAL),
        )
        val left = route(
            start("a", 200f, Section.PAD),
            start("b", 300f, Section.PAD),
            start("c", 400f, Section.ARPEGGIO),
            start("d", 500f, Section.ARPEGGIO),
        )
        for (routes in listOf(right, left)) {
            for (a in routes) for (b in routes) if (a !== b) assertFalse("${a.link} ${b.link}", crosses(a, b))
        }
    }

    @Test
    fun linesIntoOnePortKeepApart() {
        val ends = route(start("a", 0f, Section.PAD), start("b", 40f, Section.PAD), start("c", 80f, Section.PAD)).map { it.points.last().x }
        assertEquals(listOf(33f, 45f, 57f), ends.sorted())
    }

    @Test
    fun eachKnobRunsAlongOneLaneAndDropsIntoItsPorts() {
        val starts = listOf(
            start("a", 80f, Section.ARPEGGIO, Section.DRUMS, y = -60f),
            start("b", 250f, Section.DRUMS, Section.GLOBAL, y = -60f),
            start("c", 420f, Section.ARPEGGIO, Section.DRUMS, Section.GLOBAL, y = -60f),
        )
        val routes = routeFromKnobs(starts, ports, -50f..-10f, spacing = 12f, corner = 5f)
        assertEquals(7, routes.size)
        for (route in routes) {
            assertTrue(route.isFromKnob)
            assertEquals(starts.first { it.sourceId == route.link.sourceId }.from, route.points.first())
            assertEquals(0f, route.points.last().y, 1e-3f)
            val port = ports.getValue(route.link.section)
            assertTrue(route.points.last().x in port.left..port.right)
        }
        // 横の線は、つまみごとに 1 本で、重ならない。
        val lanes = routes.groupBy { it.link.sourceId }.mapValues { (_, own) ->
            own.flatMap { it.points.zipWithNext() }.filter { (a, b) -> a.y == b.y && a.x != b.x }.map { it.first.y }.toSet()
        }
        assertTrue(lanes.values.all { it.size == 1 })
        assertEquals(3, lanes.values.flatten().toSet().size)
    }

    @Test
    fun knobLanesAreStackedToAvoidCrossings() {
        // 左のつまみの線を下に通せば、交わらない。
        val starts = listOf(start("left", 0f, Section.GLOBAL, y = -60f), start("right", 100f, Section.GLOBAL, y = -60f))
        for (order in listOf(starts, starts.reversed())) {
            val routes = routeFromKnobs(order, ports, -50f..-10f, spacing = 12f, corner = 5f)
            assertFalse(crosses(routes[0], routes[1]))
        }
    }

    @Test
    fun knobsWithoutConnectionsDrawNothing() = assertTrue(routeFromKnobs(emptyList(), ports, -50f..-10f, 12f, 5f).isEmpty())

    @Test
    fun cornersAreCutWithoutMovingTheEnds() {
        val points = cutCorners(listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 4f)), 5f)
        assertEquals(listOf(Offset(0f, 0f), Offset(98f, 0f), Offset(100f, 2f), Offset(100f, 4f)), points)
        // 長さのない区間があっても壊れない。
        val same = cutCorners(listOf(Offset(1f, 1f), Offset(1f, 1f), Offset(5f, 1f)), 5f)
        assertTrue(same.all { it.x.isFinite() && it.y.isFinite() })
    }
}

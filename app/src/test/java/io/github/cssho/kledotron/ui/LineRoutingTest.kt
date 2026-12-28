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
    fun raisedSourcesReachThePortsFromAbove() {
        val starts = listOf(start("a", 20f, Section.DRUMS, y = -60f), start("b", 300f, Section.PAD, y = -60f))
        val routes = routeDownToPorts(starts, ports, -50f..-10f, spacing = 12f, corner = 5f)
        for ((start, route) in starts zip routes.sortedBy { it.link.sourceId }) {
            assertTrue(route.isRaised)
            assertEquals(start.from, route.points.first())
            assertEquals(0f, route.points.last().y, 1e-3f)
            assertTrue(route.points.all { it.y in -60f..0f })
        }
    }

    @Test
    fun linesFromBackRowsPassBetweenTheCells() {
        val cells = (0 until 15).associate { i ->
            val (left, top) = i % 5 * 70f to i / 5 * 80f
            "$i" to Rect(left, top, left + 70f, top + 72f)
        }
        // どの段からも、左右の両方へ向かわせる。
        val paths = pathsBetweenCells(cells, cells.keys.associateWith { if (it.toInt() % 2 == 0) 0f else 350f }, end = 232f, spacing = 5f, gap = 3f)
        assertEquals(cells.keys, paths.keys)
        for ((id, path) in paths) {
            assertEquals(cells.getValue(id).center.x, path.first().x, 1e-3f)
            // 円と名前がある、枠の真ん中を通らない。
            for ((a, b) in path.zipWithNext()) for ((other, cell) in cells) {
                val isInside = maxOf(a.x, b.x) > cell.left + 12f && minOf(a.x, b.x) < cell.right - 12f && maxOf(a.y, b.y) > cell.top && minOf(a.y, b.y) < cell.bottom
                assertFalse("$id は $other の上を通る", isInside)
            }
        }
        val routes = paths.map { (id, path) -> LineRoute(path, Link(id, Section.PAD), Origin.USER) }
        for (a in routes) for (b in routes) if (a !== b) assertFalse("${a.link} ${b.link}", crosses(a, b))
    }

    @Test
    fun connectedSourcesStandAboveTheirPorts() {
        val items = listOf("x", "y", "a", "b", "c")
        // 真ん中の受け口を取り合う 2 つは、隣り合う。
        val middle = placeAbovePorts(items, mapOf("x" to 0.5f, "y" to 0.5f), 5)
        assertEquals(items.toSet(), middle.toSet())
        assertTrue("x" == middle[2] || "y" == middle[2])
        assertEquals(1, middle.indexOf("y") - middle.indexOf("x"))
        // 左右の順は、つなぎ先の順。
        assertEquals(listOf("y", "a", "b", "c", "x"), placeAbovePorts(items, mapOf("x" to 0.9f, "y" to 0.1f), 5))
        assertEquals(listOf("a", null, "x"), placeAbovePorts(listOf("x", "a"), mapOf("x" to 1f), 3))
        assertEquals(items, placeAbovePorts(items, emptyMap(), 5))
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

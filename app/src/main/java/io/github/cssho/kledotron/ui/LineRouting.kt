package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import kotlin.math.min

/**
 * ラインの出発点。
 *
 * @param laneX 文字を避けて縦に下りるすき間の位置。
 * @param detour すき間へ入る前に、先に下りておく場所。
 */
class LineStart(
    val sourceId: String,
    val from: Offset,
    val laneX: Float,
    val sections: List<Section>,
    val detour: Offset? = null,
)

/** 1 つのソースから出るライン。幹が下りた所で、受け口ごとに枝分かれする。 */
class LineRoute(val sourceId: String, val trunk: List<Offset>, val branches: Map<Section, List<Offset>>)

/**
 * ソースから受け口までの経路。
 *
 * 同じすき間を通る幹、横に渡る線、同じ受け口に入る線は、重ならないように少しずつずらす。
 *
 * @param bus 横に渡る線を通す範囲。
 */
fun routeToPorts(
    starts: List<LineStart>,
    ports: Map<Section, Rect>,
    bus: ClosedFloatingPointRange<Float>,
    laneWidth: Float,
    spacing: Float,
    corner: Float,
): List<LineRoute> {
    // 下にあるソースほど左に置くと、すき間へ入る横線がほかの幹を横切らない。
    val lanes = starts.groupBy { it.laneX }.toSortedMap().flatMap { (laneX, sharing) ->
        val step = min(spacing, laneWidth / sharing.size)
        sharing.sortedByDescending { it.from.y }.mapIndexed { i, start ->
            start to laneX + (i - (sharing.size - 1) / 2f) * step
        }
    }
    val users = Section.entries.associateWith { section -> lanes.map { it.first }.filter { section in it.sections } }
    return lanes.mapIndexed { i, (start, x) ->
        val y = bus.start + (bus.endInclusive - bus.start) * (i + 0.5f) / lanes.size
        val branches = start.sections.filter { it in ports }.associateWith { section ->
            val port = ports.getValue(section)
            val sharing = users.getValue(section)
            val portX = port.left + port.width * (sharing.indexOf(start) + 1) / (sharing.size + 1)
            cutCorners(listOf(Offset(x, y), Offset(portX, y), Offset(portX, port.top)), corner)
        }
        val entry = start.detour?.let { listOf(Offset(it.x, start.from.y), it, Offset(x, it.y)) }
            ?: listOf(Offset(x, start.from.y))
        LineRoute(start.sourceId, cutCorners(listOf(start.from) + entry + Offset(x, y), corner), branches)
    }
}

/** 直角の角を、斜めの線で落とす。 */
fun cutCorners(points: List<Offset>, corner: Float): List<Offset> {
    if (points.size < 3) return points
    val result = mutableListOf(points.first())
    for ((before, at, after) in points.windowed(3)) {
        val (a, b) = before - at to after - at
        val cut = minOf(corner, a.getDistance() / 2, b.getDistance() / 2)
        if (cut <= 0f) continue
        result += at + a / a.getDistance() * cut
        result += at + b / b.getDistance() * cut
    }
    return result + points.last()
}

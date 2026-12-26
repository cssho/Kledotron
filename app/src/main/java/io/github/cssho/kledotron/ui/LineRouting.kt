package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import kotlin.math.abs

/**
 * ラインの出発点。
 *
 * @param laneX 文字を避けて縦に下りるすき間の位置。
 * @param detour すき間へ入る前に、先に下りておく場所。
 */
class LineStart(
    val sourceId: String,
    val origin: Origin,
    val from: Offset,
    val laneX: Float,
    val sections: List<Section>,
    val detour: Offset? = null,
)

data class Link(val sourceId: String, val section: Section)

/**
 * 束ねたラインの一区間。[links] の中で一番大きい動きを、明るさにする。
 *
 * @param origin 出どころの色。違う色が混ざる、受け口の手前では null。
 * @param track 粒の流れをそろえる、ひと続きの線の名前。
 * @param before [track] の始まりから、この区間までの長さ。
 */
class LineRoute(
    val points: List<Offset>,
    val links: List<Link>,
    val origin: Origin?,
    val track: String,
    val before: Float,
)

/** @param joints 縦の線と横の線が、つながっている所。交わるだけの所と見分ける。 */
class LineLayout(val routes: List<LineRoute>, val joints: List<LineRoute>)

private class Lane(val x: Float, val origin: Origin, val starts: List<LineStart>)

/**
 * ソースから受け口までの経路。
 *
 * 線が増えすぎないように、同じすき間を下りる線は色ごとに、横に渡る線は受け口ごとに 1 本に束ねる。
 *
 * @param bus 横に渡る線を通す範囲。
 * @param spacing 同じすき間を通る、色の違う線の間隔。
 */
fun routeToPorts(
    starts: List<LineStart>,
    ports: Map<Section, Rect>,
    bus: ClosedFloatingPointRange<Float>,
    spacing: Float,
    corner: Float,
): LineLayout {
    val used = Section.entries.filter { section -> section in ports && starts.any { section in it.sections } }
    // 左の受け口ほど上を通すと、受け口へ下りる線がほかの横線をあまり横切らない。
    val busY = used.withIndex().associate { (i, section) ->
        section to bus.start + (bus.endInclusive - bus.start) * (i + 0.5f) / used.size
    }
    val lanes = starts.filter { start -> start.sections.any { it in busY } }.groupBy { it.laneX }.flatMap { (x, sharing) ->
        // 環境のソースは下の段に多い。左に置くと、入ってくる線がもう一方を横切りにくい。
        val byOrigin = sharing.groupBy { it.origin }.toSortedMap(compareByDescending { it == Origin.ENVIRONMENT })
        byOrigin.entries.mapIndexed { i, (origin, group) ->
            Lane(x + (i - (byOrigin.size - 1) / 2f) * spacing, origin, group.sortedBy { it.from.y })
        }
    }
    val routes = mutableListOf<LineRoute>()
    val joints = mutableListOf<LineRoute>()
    for (lane in lanes) {
        val links = lane.starts.flatMap { start -> start.sections.filter { it in busY }.map { Link(start.sourceId, it) } }
        val entryY = mutableMapOf<String, Float>()
        for (start in lane.starts) {
            val turn = start.detour?.let { listOf(Offset(it.x, start.from.y), it, Offset(lane.x, it.y)) }
                ?: listOf(Offset(lane.x, start.from.y))
            val end = Offset(lane.x, turn.last().y + corner * 2)
            entryY[start.sourceId] = end.y
            val points = cutCorners(listOf(start.from) + turn + end, corner)
            routes += LineRoute(points, links.filter { it.sourceId == start.sourceId }, lane.origin, start.sourceId, 0f)
        }
        val track = "${lane.origin}${lane.x}"
        val stops = (entryY.values + links.map { busY.getValue(it.section) }).distinct().sorted()
        for ((top, bottom) in stops.zipWithNext()) {
            val passing = links.filter { entryY.getValue(it.sourceId) <= top && busY.getValue(it.section) >= bottom }
            if (passing.isEmpty()) continue
            val points = listOf(Offset(lane.x, top), Offset(lane.x, bottom))
            routes += LineRoute(points, passing, lane.origin, track, top - stops.first())
        }
        for ((section, joined) in links.groupBy { it.section }) {
            joints += LineRoute(listOf(Offset(lane.x, busY.getValue(section))), joined, lane.origin, track, 0f)
        }
    }
    for (section in used) {
        val port = ports.getValue(section)
        val y = busY.getValue(section)
        val feeding = lanes.map { lane ->
            lane.x to lane.starts.filter { section in it.sections }.map { Link(it.sourceId, section) }
        }.filter { it.second.isNotEmpty() }
        val arms = feeding.partition { it.first <= port.center.x }
        // 左右の遠いほうから受け口へ向かって、合流しながら進む。
        for (arm in listOf(arms.first.sortedBy { it.first }, arms.second.sortedByDescending { it.first })) {
            for (i in arm.indices) {
                val at = Offset(arm[i].first, y)
                val points = if (i < arm.lastIndex) {
                    listOf(at, Offset(arm[i + 1].first, y))
                } else {
                    cutCorners(listOf(at, Offset(port.center.x, y), Offset(port.center.x, port.top)), corner)
                }
                val joined = arm.take(i + 1).flatMap { it.second }
                val before = abs(at.x - arm.first().first)
                routes += LineRoute(points, joined, null, "$section${arm.first().first}", before)
            }
        }
    }
    return LineLayout(routes, joints)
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

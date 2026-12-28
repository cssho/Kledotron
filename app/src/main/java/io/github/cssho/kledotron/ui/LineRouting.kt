package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import kotlin.math.abs

/**
 * ラインの出発点。
 *
 * @param from 受け口へ向かい始める所。受け口より下のソースでは、メーターの円の上端。
 * @param lead メーターから [from] までに通る所。
 */
class LineStart(val sourceId: String, val origin: Origin, val from: Offset, val sections: List<Section>, val lead: List<Offset> = emptyList())

data class Link(val sourceId: String, val section: Section)

/** ソースから受け口までの、1 本のライン。 */
class LineRoute(val points: List<Offset>, val link: Link, val origin: Origin, val isRaised: Boolean = false)

private class Run(val start: LineStart, val section: Section, val endX: Float) {
    val startX get() = start.from.x
    var level = 0

    fun overlaps(other: Run, margin: Float) =
        maxOf(startX, endX) + margin > minOf(other.startX, other.endX) &&
            minOf(startX, endX) - margin < maxOf(other.startX, other.endX)
}

/**
 * ソースから、上にある受け口までの経路。まっすぐ上がり、[bus] の中で横に渡ってから、受け口の下の辺に入る。
 *
 * ソースが受け口の順に並んでいれば、どの線も交わらない。
 *
 * @param bus 横に渡る線を通す範囲。
 * @param spacing 同じ受け口に入る線の間隔。
 */
fun routeToPorts(
    starts: List<LineStart>,
    ports: Map<Section, Rect>,
    bus: ClosedFloatingPointRange<Float>,
    spacing: Float,
    corner: Float,
): List<LineRoute> {
    val runs = Section.entries.filter { it in ports }.flatMap { section ->
        val port = ports.getValue(section)
        val feeding = starts.filter { section in it.sections }.sortedBy { it.from.x }
        val gap = if (feeding.size > 1) minOf(spacing, port.width * 0.7f / (feeding.size - 1)) else 0f
        feeding.mapIndexed { i, start -> Run(start, section, port.center.x + (i - (feeding.size - 1) / 2f) * gap) }
    }
    val (rightward, leftward) = runs.partition { it.endX >= it.startX }
    // 向かう先に近い線ほど上を通すと、後から上がってくる線とぶつからない。
    val ordered = rightward.sortedWith(compareBy({ it.startX }, { it.endX })) +
        leftward.sortedWith(compareBy({ -it.startX }, { -it.endX }))
    for ((i, run) in ordered.withIndex()) {
        run.level = ordered.take(i).filter { it.overlaps(run, corner * 2) }.maxOfOrNull { it.level + 1 } ?: 0
    }
    val levels = (ordered.maxOfOrNull { it.level } ?: 0) + 1
    return ordered.map { run ->
        val y = bus.start + (bus.endInclusive - bus.start) * (run.level + 0.5f) / levels
        val port = ports.getValue(run.section)
        val points = if (abs(run.endX - run.startX) < 1f) {
            listOf(run.start.from, Offset(run.endX, port.bottom))
        } else {
            listOf(run.start.from, Offset(run.startX, y), Offset(run.endX, y), Offset(run.endX, port.bottom))
        }
        LineRoute(cutCorners(run.start.lead + points, corner), Link(run.start.sourceId, run.section), run.start.origin)
    }
}

/** 受け口より上のソースから、下にある受け口までの経路。[routeToPorts] の上下を返したもの。 */
fun routeDownToPorts(
    starts: List<LineStart>,
    ports: Map<Section, Rect>,
    bus: ClosedFloatingPointRange<Float>,
    spacing: Float,
    corner: Float,
): List<LineRoute> {
    fun flip(at: Offset) = Offset(at.x, -at.y)
    return routeToPorts(
        starts.map { LineStart(it.sourceId, it.origin, flip(it.from), it.sections, it.lead.map(::flip)) },
        ports.mapValues { (_, port) -> Rect(port.left, -port.bottom, port.right, -port.top) },
        -bus.endInclusive..-bus.start,
        spacing,
        corner,
    ).map { LineRoute(it.points.map(::flip), it.link, it.origin, isRaised = true) }
}

/**
 * 1 段に並べる順。つなぎ先があるものを、その真上に近い列に置き、残りの列をほかのもので埋める。
 *
 * @param aims つなぎ先の横の位置(0〜1)。[items] にあるものだけを見る。
 * @return 左の列から順に並べたもの。空く列は null。
 */
fun <T> placeAbovePorts(items: List<T>, aims: Map<T, Float>, columns: Int): List<T?> {
    val aimed = items.filter { it in aims }.sortedBy { aims.getValue(it) }
    val free = (0 until columns).toMutableList()
    val taken = aimed.map { item ->
        val aim = aims.getValue(item) * columns - 0.5f
        free.minBy { abs(it - aim) }.also(free::remove)
    }
    // 近い列を取り合っても、左右の順は、つなぎ先の順のままにする。
    val placed = taken.sorted().zip(aimed).toMap()
    val rest = items.filter { it !in aims }.iterator()
    return List(columns) { placed[it] ?: if (rest.hasNext()) rest.next() else null }
}

/**
 * 格子に並べたソースの下から、格子を抜けるまでの道。下に別の段がある時は、列の間を通す。
 *
 * @param cells 並んでいる全部のソースの範囲。
 * @param goals 線を引くソースと、向かう先の横の位置。
 * @param end 格子の下端。
 * @param spacing 同じ列の間を通る線の間隔。
 */
fun pathsBetweenCells(cells: Map<String, Rect>, goals: Map<String, Float>, end: Float, spacing: Float, gap: Float): Map<String, List<Offset>> {
    val columns = cells.values.map { it.left }.distinct().sorted()
    val tops = cells.values.map { it.top }.distinct().sorted()
    val (inner, last) = goals.keys.filter { it in cells }.partition { cells.getValue(it).top < tops.last() }
    val paths = last.associateWith { id -> cells.getValue(id).let { listOf(Offset(it.center.x, it.bottom + gap)) } }.toMutableMap()
    fun goesRight(id: String): Boolean {
        val cell = cells.getValue(id)
        return cell.left != columns.last() && (cell.left == columns.first() || goals.getValue(id) >= cell.center.x)
    }
    val byGap = inner.groupBy { id ->
        val left = cells.getValue(id).left
        if (goesRight(id)) columns.first { it > left } else left
    }
    for ((middle, ids) in byGap) {
        // 上の段の線ほど内側を通すと、下の段から入ってくる線とぶつからない。
        val (fromLeft, fromRight) = ids.partition(::goesRight)
        val ordered = fromLeft.sortedByDescending { cells.getValue(it).top } + fromRight.sortedBy { cells.getValue(it).top }
        ordered.forEachIndexed { i, id ->
            val cell = cells.getValue(id)
            val x = middle + (i - (ordered.size - 1) / 2f) * spacing
            val turn = tops.first { it > cell.top } - gap
            paths[id] = listOf(Offset(cell.center.x, minOf(cell.bottom + gap, turn - 1f)), Offset(cell.center.x, turn), Offset(x, turn), Offset(x, end))
        }
    }
    return paths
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

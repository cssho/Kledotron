package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import kotlin.math.abs

/**
 * ラインの出発点。
 *
 * @param from 受け口へ向かい始める所。センサーではメーターの円の上端、つまみでは名前の下。
 */
class LineStart(val sourceId: String, val origin: Origin, val from: Offset, val sections: List<Section>)

data class Link(val sourceId: String, val section: Section)

/** ソースから受け口までの、1 本のライン。 */
class LineRoute(val points: List<Offset>, val link: Link, val origin: Origin, val isFromKnob: Boolean = false)

private class Run(val start: LineStart, val section: Section, val endX: Float) {
    val startX get() = start.from.x
    var level = 0

    fun overlaps(other: Run, margin: Float) =
        maxOf(startX, endX) + margin > minOf(other.startX, other.endX) &&
            minOf(startX, endX) - margin < maxOf(other.startX, other.endX)
}

/** 同じ受け口に入る線を、出発点の左右の順に、少しずつ離して入れる。 */
private fun runsInto(ports: Map<Section, Rect>, starts: List<LineStart>, spacing: Float): List<Run> =
    Section.entries.filter { it in ports }.flatMap { section ->
        val port = ports.getValue(section)
        val feeding = starts.filter { section in it.sections }.sortedBy { it.from.x }
        val gap = if (feeding.size > 1) minOf(spacing, port.width * 0.7f / (feeding.size - 1)) else 0f
        feeding.mapIndexed { i, start -> Run(start, section, port.center.x + (i - (feeding.size - 1) / 2f) * gap) }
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
    val runs = runsInto(ports, starts, spacing)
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
        LineRoute(cutCorners(points, corner), Link(run.start.sourceId, run.section), run.start.origin)
    }
}

/**
 * つまみから、下にある受け口までの経路。つまみごとに 1 本の横の線へまとめ、そこから受け口へ下ろす。
 *
 * 1 つのつまみが離れたパートにも効くので、交わりはなくせない。一番少なくなる順に、横の線を重ねる。
 */
fun routeFromKnobs(
    starts: List<LineStart>,
    ports: Map<Section, Rect>,
    bus: ClosedFloatingPointRange<Float>,
    spacing: Float,
    corner: Float,
): List<LineRoute> {
    val runs = runsInto(ports, starts, spacing).groupBy { it.start }
    val lanes = ordersOf(runs.values.toList()).minBy(::crossings)
    return lanes.flatMapIndexed { i, branches ->
        val y = bus.start + (bus.endInclusive - bus.start) * (i + 0.5f) / lanes.size
        branches.map { run ->
            val end = Offset(run.endX, ports.getValue(run.section).top)
            val points = if (abs(run.endX - run.startX) < 1f) {
                listOf(run.start.from, end)
            } else {
                listOf(run.start.from, Offset(run.startX, y), Offset(run.endX, y), end)
            }
            LineRoute(cutCorners(points, corner), Link(run.start.sourceId, run.section), run.start.origin, isFromKnob = true)
        }
    }
}

/** 横の線を、上からこの順に重ねた時に、縦の線と交わる数。 */
private fun crossings(lanes: List<List<Run>>): Int {
    fun spanOf(lane: List<Run>) = (lane.map { it.endX } + lane.first().startX).let { it.min()..it.max() }
    return lanes.withIndex().sumOf { (i, upper) ->
        lanes.drop(i + 1).sumOf { lower ->
            val passing = if (lower.first().startX in spanOf(upper)) 1 else 0
            passing + upper.count { it.endX in spanOf(lower) }
        }
    }
}

private fun <T> ordersOf(items: List<T>): List<List<T>> =
    if (items.isEmpty()) listOf(emptyList()) else items.flatMap { first -> ordersOf(items - first).map { listOf(first) + it } }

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

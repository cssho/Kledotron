package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Origin
import kotlin.math.abs

/**
 * ラインの出発点。
 *
 * @param from メーターの円の上端。
 */
class LineStart(val sourceId: String, val origin: Origin, val from: Offset, val sections: List<Section>)

data class Link(val sourceId: String, val section: Section)

/** ソースから受け口までの、1 本のライン。 */
class LineRoute(val points: List<Offset>, val link: Link, val origin: Origin)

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
        LineRoute(cutCorners(points, corner), Link(run.start.sourceId, run.section), run.start.origin)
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

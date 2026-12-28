package io.github.cssho.kledotron.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.patch.linkMovement
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.withSign

private val LineWidth = 1.25.dp
private val DotGap = 44.dp
private val Corner = 5.dp
/** メーターの円と、線の間。 */
private val LineGap = 3.dp
/** 動いていない接続の明るさ。 */
private const val QUIET = 0.13f
/** 灰色の線と受け口の枠は、光の広がりを狭くして、芯を見せる。 */
const val MERGED_HALO = 0.45f
val MergedColor = Color(0xFFC4C4C4)
val MergedWidth = 1.25.dp
/** これより小さい動きには、向きを付けない。 */
private const val LEAST_MOVEMENT = 0.01f
private const val SMOOTHING_SECONDS = 0.12f
private const val LONGEST_GAP_SECONDS = 0.25f

/** @param least 動いていない時の明るさ。 */
private enum class Tone(val least: Float, val gain: Float) {
    NORMAL(QUIET, 1f),
    CHOSEN(0.7f, 1f),
    /** 受け口より上のソースの線を見やすくする間の、下のソースの線。 */
    BEHIND(QUIET, 0.6f),
    /** ほかのソースを選んでいる間。 */
    ASIDE(QUIET, 0.45f),
}

/** 1 つのソースから流れる光。同じソースの枝は、粒の位置をそろえる。 */
private class LineMotion {
    private var lastNanos = 0L
    private val levels = mutableMapOf<Any, Float>()
    private var travelledDp = 0f

    /** 前に描いてからの時間。動きを切っている時は 0。 */
    private var seconds = 0f

    fun advance(nowNanos: Long) {
        seconds = ((nowNanos - lastNanos) / 1e9f).coerceIn(0f, LONGEST_GAP_SECONDS)
        lastNanos = nowNanos
        if (levels.isEmpty()) return
        // 大きく動いているほど、速く流れる。
        travelledDp = (travelledDp + (20f + 170f * levels.values.maxOf(::abs)) * seconds) % DotGap.value
    }

    fun level(key: Any, target: Float, isAnimated: Boolean): Float {
        val before = levels[key] ?: target
        val rate = if (isAnimated) 1f - exp(-seconds / SMOOTHING_SECONDS) else 1f
        return (before + (target - before) * rate).also { levels[key] = it }
    }

    fun offset(density: Density) = with(density) { travelledDp.dp.toPx() }
}

/**
 * プラスの動きは明るい粒、マイナスの動きは暗い切れ目を流して見分ける。
 *
 * @param movement 動きの大きさと向き(-1〜1)。
 * @param tone 選んでいる線かどうか。
 */
private fun GlowScope.glowPath(points: List<Offset>, color: Color, movement: Float, motion: LineMotion, tone: Tone) {
    // 小さな動きも見分けられるように、暗い側を持ち上げる。
    val light = abs(movement).pow(0.6f)
    // 切れ目は細かく並べて、破線に見せる。
    val gap = with(scope) { DotGap.toPx() } / if (movement < 0f) 3 else 1
    var travelled = 0f
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val flow = if (abs(movement) > LEAST_MOVEMENT) {
            Flow(motion.offset(scope) - travelled, gap, light * tone.gain, isDark = movement < 0f)
        } else {
            null
        }
        line(a, b, color, (tone.least + (1f - tone.least) * light) * tone.gain, LineWidth, flow)
        travelled += (b - a).getDistance()
    }
}

/** プレイ画面のライン全体の動き。接続ごとの明るさと、ひと続きの線ごとの粒の位置を持つ。 */
private class PlayMotion {
    private var lastNanos = 0L
    private var seconds = 0f
    private val levels = mutableMapOf<Link, Float>()
    private val tracks = mutableMapOf<String, LineMotion>()

    fun advance(nowNanos: Long) {
        seconds = ((nowNanos - lastNanos) / 1e9f).coerceIn(0f, LONGEST_GAP_SECONDS)
        lastNanos = nowNanos
        for (track in tracks.values) track.advance(nowNanos)
    }

    fun move(link: Link, target: Float) {
        val before = levels[link] ?: target
        val rate = if (lastNanos != 0L) 1f - exp(-seconds / SMOOTHING_SECONDS) else 1f
        levels[link] = before + (target - before) * rate
    }

    fun movementOf(link: Link) = levels[link] ?: 0f

    /** 粒の速さは、同じソースから出る線の中で、一番大きい動きに合わせる。 */
    fun track(link: Link, movement: Float): LineMotion {
        val motion = tracks.getOrPut(link.sourceId) { LineMotion() }
        motion.level(link, movement, isAnimated = false)
        return motion
    }
}

/** 今の部品の位置に合わせた、プレイ画面の線。 */
@Composable
fun rememberPlayRoutes(anchors: Anchors, sources: SourceRegistry, holder: PatchHolder, wiring: Wiring): State<List<LineRoute>> {
    val density = LocalDensity.current
    return remember(anchors, density) {
        derivedStateOf { with(density) { playRoutes(anchors, sources, holder.connections.keys, wiring.focusId) } }
    }
}

/** プレイ画面の、並んでいるソースから、パートの受け口へのライン。引いている途中の線も描く。 */
@Composable
fun PlayLines(
    routes: List<LineRoute>,
    anchors: Anchors,
    sources: SourceRegistry,
    holder: PatchHolder,
    wiring: Wiring,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    modifier: Modifier = Modifier,
) {
    // 経路が変わったら、古い線の動きは捨てる。
    val motion = remember(routes) { PlayMotion() }
    val byId = remember(sources) { sources.all.associateBy { it.id } }
    val changes = {
        watch(isPlaying, frame, animationFrame)
        wiring.pointer
        wiring.focusId
        wiring.section
    }
    GlowCanvas(changes = { changes().let {} }, modifier, isLayered = true) {
        changes()
        motion.advance(animationFrame.longValue)
        val focus = wiring.focusId
        val section = wiring.section
        val hasRaised = routes.any { it.isRaised }
        for (route in routes) {
            val link = route.link
            val contribution = if (isPlaying) byId.getValue(link.sourceId).contribution else 0f
            val level = holder.patch.linkMovement(link.sourceId, link.section, contribution)
            // 送り先ごとに上げ下げが違うことがあるので、ここではソースが動いた向きを見せる。
            motion.move(link, abs(level).withSign(contribution))
            val movement = motion.movementOf(link)
            val tone = when {
                focus == null -> if (hasRaised && !route.isRaised) Tone.BEHIND else Tone.NORMAL
                link.sourceId == focus && (section == null || link.section == section) -> Tone.CHOSEN
                else -> Tone.ASIDE
            }
            glowPath(route.points, route.origin.color, movement, motion.track(link, movement), tone)
        }
        val pointer = wiring.pointer
        val from = focus?.let { anchors[Part.Dial(it)] }
        if (pointer != null && from != null) with(scope) {
            val cell = anchors[Part.Cell(focus)] ?: from
            val isRaised = anchors[Part.RaisedArea]?.contains(from.center) == true
            val start = Offset(from.center.x, if (isRaised) cell.bottom + LineGap.toPx() else from.top - LineGap.toPx())
            val turn = pointer.y + (start.y - pointer.y) * 0.35f
            val path = listOf(start, Offset(start.x, turn), Offset(pointer.x, turn), pointer)
            for ((a, b) in cutCorners(path, Corner.toPx()).zipWithNext()) line(a, b, byId.getValue(focus).origin.color, 1f, 2.dp)
        }
    }
}

/** 描き直すきっかけになる値を読む。止めている間は [animationFrame] が進まないので、描き直しも起きない。 */
private fun watch(isPlaying: Boolean, frame: LongState, animationFrame: LongState) {
    animationFrame.longValue
    if (isPlaying) frame.longValue
}

private fun Density.playRoutes(anchors: Anchors, sources: SourceRegistry, connected: Set<Route>, focusId: String?): List<LineRoute> {
    val ports = Section.entries.mapNotNull { section -> anchors[Part.Port(section)]?.let { section to it } }.toMap()
    val area = anchors[Part.SourceArea] ?: return emptyList()
    val bottom = ports.values.maxOfOrNull { it.bottom } ?: return emptyList()
    fun sectionsOf(id: String) = Section.entries.filter { section -> connected.any { it.sourceId == id && it.destination.section == section } }
    val raised = anchors[Part.RaisedArea]
    // 全部の線を出すとごちゃつくので、つまみの線は、触れている時だけ出す。
    val starts = sources.all.filter { it !in sources.macros || it.id == focusId }.mapNotNull { source ->
        val sections = sectionsOf(source.id)
        val dial = anchors[Part.Dial(source.id)]
        if (sections.isEmpty() || dial == null || raised?.contains(dial.center) == true) return@mapNotNull null
        // スクロールで隠れているソースからは引かない。
        if (dial.center.x !in area.left..area.right) return@mapNotNull null
        LineStart(source.id, source.origin, Offset(dial.center.x, dial.top - LineGap.toPx()), sections)
    }
    val below = routeToPorts(
        starts,
        ports,
        bus = bottom + 8.dp.toPx()..area.top - 6.dp.toPx(),
        spacing = 12.dp.toPx(),
        corner = Corner.toPx(),
    )
    return if (raised == null) below else below + raisedRoutes(anchors, sources, ports, raised, ::sectionsOf)
}

/** 広げて並べたソースから、下にある受け口へのライン。 */
private fun Density.raisedRoutes(
    anchors: Anchors,
    sources: SourceRegistry,
    ports: Map<Section, Rect>,
    area: Rect,
    sectionsOf: (String) -> List<Section>,
): List<LineRoute> {
    val cells = sources.all.mapNotNull { source -> anchors[Part.Cell(source.id)]?.takeIf { it.center in area }?.let { source.id to it } }.toMap()
    val sections = cells.keys.associateWith { id -> sectionsOf(id).filter { it in ports } }.filterValues { it.isNotEmpty() }
    val goals = sections.mapValues { (_, targets) -> targets.map { ports.getValue(it).center.x }.average().toFloat() }
    val paths = pathsBetweenCells(cells, goals, area.bottom, spacing = 5.dp.toPx(), gap = LineGap.toPx())
    val starts = sources.all.mapNotNull { source ->
        val path = paths[source.id] ?: return@mapNotNull null
        LineStart(source.id, source.origin, path.last(), sections.getValue(source.id), path.dropLast(1))
    }
    val bus = area.bottom + 6.dp.toPx()..ports.values.minOf { it.top } - 8.dp.toPx()
    return routeDownToPorts(starts, ports, bus, spacing = 12.dp.toPx(), corner = Corner.toPx())
}

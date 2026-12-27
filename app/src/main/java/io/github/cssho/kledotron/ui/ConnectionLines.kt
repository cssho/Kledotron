package io.github.cssho.kledotron.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.Patch
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.patch.linkMovement
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.withSign

private val LineWidth = 1.25.dp
private val DotGap = 44.dp
private val Corner = 5.dp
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
 * @param before この線より手前までの長さ。粒の間隔を、枝分かれの前後でそろえるのに使う。
 */
private fun GlowScope.glowPath(points: List<Offset>, color: Color, movement: Float, motion: LineMotion, before: Float) {
    // 小さな動きも見分けられるように、暗い側を持ち上げる。
    val light = abs(movement).pow(0.6f)
    // 切れ目は細かく並べて、破線に見せる。
    val gap = with(scope) { DotGap.toPx() } / if (movement < 0f) 3 else 1
    var travelled = before
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val flow = if (abs(movement) > LEAST_MOVEMENT) {
            Flow(motion.offset(scope) - travelled, gap, light, isDark = movement < 0f)
        } else {
            null
        }
        line(a, b, color, QUIET + (1f - QUIET) * light, LineWidth, flow)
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

    /** 束ねた中で、一番大きい動き。 */
    fun movementOf(route: LineRoute): Float {
        var largest = 0f
        for (i in route.links.indices) {
            val movement = levels[route.links[i]] ?: 0f
            if (abs(movement) > abs(largest)) largest = movement
        }
        return largest
    }

    /** 粒の速さは、その線の中で一番大きい動きに合わせる。 */
    fun track(route: LineRoute, movement: Float): LineMotion {
        val motion = tracks.getOrPut(route.track) { LineMotion() }
        motion.level(route, movement, isAnimated = false)
        return motion
    }
}

/** プレイ画面の、全ソースから 4 つの受け口へのライン。表示専用。詳しいつながりは、つなぐ画面で見せる。 */
@Composable
fun PlayLines(
    anchors: Anchors,
    sources: SourceRegistry,
    holder: PatchHolder,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val layout by remember(anchors, density) {
        derivedStateOf { with(density) { playRoutes(anchors, sources, holder.connections.keys) } }
    }
    val links by remember { derivedStateOf { layout.routes.flatMap { it.links }.distinct() } }
    // 経路が変わったら、古い線の動きは捨てる。
    val motion = remember(layout) { PlayMotion() }
    val byId = remember(sources) { sources.all.associateBy { it.id } }
    GlowCanvas(changes = { watch(isPlaying, frame, animationFrame) }, modifier, isLayered = true) {
        watch(isPlaying, frame, animationFrame)
        motion.advance(animationFrame.longValue)
        for (link in links) {
            val contribution = if (isPlaying) byId.getValue(link.sourceId).contribution else 0f
            val movement = holder.patch.linkMovement(link.sourceId, link.section, contribution)
            // 送り先ごとに上げ下げが違うことがあるので、ここではソースが動いた向きを見せる。
            motion.move(link, abs(movement).withSign(contribution))
        }
        for (route in layout.routes) {
            val movement = motion.movementOf(route)
            if (route.origin == null) {
                mergedPath(route.points, abs(movement))
            } else {
                glowPath(route.points, route.origin.color, movement, motion.track(route, movement), route.before)
            }
        }
        for (joint in layout.joints) {
            val strength = QUIET + (1f - QUIET) * abs(motion.movementOf(joint)).pow(0.6f)
            dot(joint.points.first(), with(scope) { 2.dp.toPx() }, joint.origin?.color ?: MergedColor, strength)
        }
    }
}

/** 受け口の手前で束ねた線。いろいろな動きが混ざるので、色も向きも付けない。 */
private fun GlowScope.mergedPath(points: List<Offset>, level: Float) {
    val strength = QUIET + (1f - QUIET) * level.pow(0.6f)
    for (i in 1 until points.size) {
        line(points[i - 1], points[i], MergedColor, strength, MergedWidth, halo = MERGED_HALO)
    }
}

/** 描き直すきっかけになる値を読む。止めている間は [animationFrame] が進まないので、描き直しも起きない。 */
private fun watch(isPlaying: Boolean, frame: LongState, animationFrame: LongState) {
    animationFrame.longValue
    if (isPlaying) frame.longValue
}

private fun Density.playRoutes(anchors: Anchors, sources: SourceRegistry, connected: Set<Route>): LineLayout {
    val ports = Section.entries.mapNotNull { section -> anchors[Part.Port(section)]?.let { section to it } }.toMap()
    val empty = LineLayout(emptyList(), emptyList())
    val area = anchors[Part.SourceArea] ?: return empty
    val top = ports.values.minOfOrNull { it.top } ?: return empty
    val lanes = sources.metered.mapNotNull { anchors[Part.Cell(it.id)]?.right }.distinct().sorted()
    val macros = sources.macros.mapNotNull { anchors[Part.Dial(it.id)]?.center?.x }
    val starts = sources.all.mapNotNull { source ->
        val sections = Section.entries.filter { section ->
            connected.any { it.sourceId == source.id && it.destination.section == section }
        }
        val dial = anchors[Part.Dial(source.id)]
        if (sections.isEmpty() || dial == null) return@mapNotNull null
        val cell = anchors[Part.Cell(source.id)]
        // スクロールで隠れているソースからは引かない。
        if (cell != null && dial.center.y !in area.top..area.bottom) return@mapNotNull null
        // 円弧の右下の端から出る。
        val reach = dial.width / 2 * cos(Math.PI.toFloat() / 4)
        val from = dial.center + Offset(reach, reach)
        val lane = cell?.right ?: lanes.firstOrNull { it > dial.right + 8.dp.toPx() } ?: dial.right
        // マクロは、隣の名前を避けて、つまみの間を下りてからすき間へ入る。
        val next = if (cell == null) macros.firstOrNull { it > dial.center.x } else null
        val between = next?.let { (dial.center.x + it) / 2 }?.takeIf { it < lane }
        val detour = between?.let { Offset(it, area.top + 2.dp.toPx()) }
        LineStart(source.id, source.origin, from, lane + 4.dp.toPx(), sections, detour)
    }
    return routeToPorts(
        starts,
        ports,
        bus = area.bottom + 3.dp.toPx()..top - 5.dp.toPx(),
        spacing = 5.dp.toPx(),
        corner = Corner.toPx(),
    )
}

/** つなぐ画面の、選んだソースから送り先へのライン。別の区分にある送り先へは、その区分の切り替えまで引く。 */
@Composable
fun ConnectLines(
    anchors: Anchors,
    source: Source,
    section: Section,
    holder: PatchHolder,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val paths by remember(anchors, density, source, section) {
        derivedStateOf { with(density) { connectPaths(anchors, source.id, section, holder.patch) } }
    }
    val motion = remember(source) { LineMotion() }
    GlowCanvas(changes = { watch(isPlaying, frame, animationFrame) }, modifier, isLayered = true) {
        watch(isPlaying, frame, animationFrame)
        motion.advance(animationFrame.longValue)
        val contribution = if (isPlaying) source.contribution else 0f
        // 量の符号も含めた、送り先が実際に動く向きを見せる。
        val movements = paths.map { (target, points) ->
            val movement = when (target) {
                is Destination -> contribution * (holder.patch.connections[Route(source.id, target)] ?: 0f)
                is Section -> holder.patch.linkMovement(source.id, target, contribution)
                else -> 0f
            }
            points to motion.level(target, movement, animationFrame.longValue != 0L)
        }
        // 重なる所では、大きい動きを上に見せる。
        for ((points, movement) in movements.sortedBy { abs(it.second) }) {
            glowPath(points, source.origin.color, movement, motion, 0f)
        }
    }
}

/** 送り先(または区分)ごとの経路。どれも同じ縦のすき間を通る。 */
private fun Density.connectPaths(
    anchors: Anchors,
    sourceId: String,
    section: Section,
    patch: Patch,
): List<Pair<Any, List<Offset>>> {
    val area = anchors[Part.DestinationArea] ?: return emptyList()
    val sourceArea = anchors[Part.SourceArea] ?: return emptyList()
    val tabRow = anchors[Part.TabRow] ?: return emptyList()
    val laneX = area.left - 8.dp.toPx()
    val item = anchors[Part.Cell(sourceId)]?.takeIf { it.bottom in sourceArea.top..sourceArea.bottom }
    val start = if (item != null) {
        val x = item.right - 14.dp.toPx()
        val y = item.bottom + 4.dp.toPx()
        listOf(Offset(x, item.bottom), Offset(x, y), Offset(laneX, y))
    } else {
        // 選んだソースがスクロールで隠れている時は、見出しから引く。
        val title = anchors[Part.Title] ?: return emptyList()
        listOf(Offset(title.left, title.center.y), Offset(laneX, title.center.y))
    }
    val toItems = Destination.entries.filter { Route(sourceId, it) in patch.connections }.mapNotNull { destination ->
        // 開いた時も、名前の段の高さにつなぐ。
        val place = anchors[Part.Item(destination)] ?: return@mapNotNull null
        val y = place.top + 24.dp.toPx()
        if (y !in area.top..area.bottom) return@mapNotNull null
        destination to start + Offset(laneX, y) + Offset(place.left, y)
    }
    val toTabs = Section.entries.filter { it != section && patch.countFrom(sourceId, it) > 0 }.mapNotNull {
        val tab = anchors[Part.SectionTab(it)] ?: return@mapNotNull null
        val y = tabRow.top - 4.dp.toPx()
        it to start + Offset(laneX, y) + Offset(tab.center.x, y) + Offset(tab.center.x, tab.top + 8.dp.toPx())
    }
    return (toItems + toTabs).map { (target, points) -> target to cutCorners(points, Corner.toPx()) }
}

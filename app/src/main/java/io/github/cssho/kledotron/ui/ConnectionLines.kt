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
import io.github.cssho.kledotron.patch.linkLevel
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow

private val LineWidth = 1.25.dp
private val DotGap = 44.dp
private val Corner = 5.dp
/** 動いていない接続の明るさ。 */
private const val QUIET = 0.13f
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
        // 大きく動いているほど、速く流れる。
        travelledDp = (travelledDp + (20f + 170f * (levels.values.maxOrNull() ?: 0f)) * seconds) % DotGap.value
    }

    fun level(key: Any, target: Float, isAnimated: Boolean): Float {
        val before = levels[key] ?: target
        val rate = if (isAnimated) 1f - exp(-seconds / SMOOTHING_SECONDS) else 1f
        return (before + (target - before) * rate).also { levels[key] = it }
    }

    fun offset(density: Density) = with(density) { travelledDp.dp.toPx() }
}

/** @param before この線より手前までの長さ。粒の間隔を、枝分かれの前後でそろえるのに使う。 */
private fun GlowScope.glowPath(points: List<Offset>, color: Color, level: Float, motion: LineMotion, before: Float) {
    // 小さな動きも見分けられるように、暗い側を持ち上げる。
    val light = level.pow(0.6f)
    val gap = with(scope) { DotGap.toPx() }
    var travelled = before
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val flow = if (level > 0.01f) Flow(motion.offset(scope) - travelled, gap, light) else null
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

    fun levelOf(route: LineRoute): Float {
        var level = 0f
        for (i in route.links.indices) level = maxOf(level, levels[route.links[i]] ?: 0f)
        return level
    }

    /** 粒の速さは、その線の中で一番大きい動きに合わせる。 */
    fun track(route: LineRoute, level: Float): LineMotion {
        val motion = tracks.getOrPut(route.track) { LineMotion() }
        motion.level(route, level, isAnimated = false)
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
        derivedStateOf { with(density) { playRoutes(anchors, sources, holder.patch) } }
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
            motion.move(link, holder.patch.linkLevel(link.sourceId, link.section, contribution))
        }
        for (route in layout.routes) {
            val level = motion.levelOf(route)
            glowPath(route.points, route.color, level, motion.track(route, level), route.before)
        }
        for (joint in layout.joints) {
            val strength = QUIET + (1f - QUIET) * motion.levelOf(joint).pow(0.6f)
            dot(joint.points.first(), with(scope) { 2.dp.toPx() }, joint.color, strength)
        }
    }
}

/** 受け口の手前で束ねた線は、色を混ぜず、控えめな灰色にする。 */
private val LineRoute.color get() = origin?.color ?: QuietText

/** 描き直すきっかけになる値を読む。止めている間は [animationFrame] が進まないので、描き直しも起きない。 */
private fun watch(isPlaying: Boolean, frame: LongState, animationFrame: LongState) {
    animationFrame.longValue
    if (isPlaying) frame.longValue
}

private fun Density.playRoutes(anchors: Anchors, sources: SourceRegistry, patch: Patch): LineLayout {
    val ports = Section.entries.mapNotNull { section -> anchors[Part.Port(section)]?.let { section to it } }.toMap()
    val empty = LineLayout(emptyList(), emptyList())
    val area = anchors[Part.SourceArea] ?: return empty
    val top = ports.values.minOfOrNull { it.top } ?: return empty
    val lanes = sources.metered.mapNotNull { anchors[Part.Cell(it.id)]?.right }.distinct().sorted()
    val macros = sources.macros.mapNotNull { anchors[Part.Dial(it.id)]?.center?.x }
    val starts = sources.all.mapNotNull { source ->
        val sections = Section.entries.filter { patch.countFrom(source.id, it) > 0 }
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
        for ((target, points) in paths) {
            val level = when (target) {
                is Destination -> abs(contribution * (holder.patch.connections[Route(source.id, target)] ?: 0f))
                is Section -> holder.patch.linkLevel(source.id, target, contribution)
                else -> 0f
            }
            glowPath(points, source.origin.color, motion.level(target, level, animationFrame.longValue != 0L), motion, 0f)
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
        val y = item.bottom + 3.dp.toPx()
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

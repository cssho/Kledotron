package io.github.cssho.kledotron.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 名前と隣の間に、少なくとも残す幅。すき間を、下の段のラインが通る。 */
private val CellMargin = 10.dp
private val NarrowDial = 38.dp
private val WideDial = 46.dp
private val NarrowestCell = 68.dp

/** 1 ページに並べる数。これより多いと、パートへの線が混み合う。 */
private const val PER_PAGE = 7
/** 縦に持ったタブレットなど、広い画面で並べる数。 */
private const val PER_WIDE_PAGE = 11
/** 持ち上げたまま端に寄せた時に、次のページへ送るまでの時間。 */
private const val TURN_MILLIS = 600L

/** 今の曲で並べるセンサー。並べ方を決めた曲では、それを端末に覚えておく。 */
class Shelf(
    val ids: List<String>,
    /** 並べていないもの。 */
    val others: List<Source>,
    val isArranged: Boolean,
    val pager: PagerState,
    private val pageCount: (Int) -> Unit,
    private val holder: PatchHolder,
    private val save: (List<String>?) -> Unit,
) {
    fun countPages(count: Int) = pageCount(count)

    fun arrange(next: List<String>) {
        if (next != ids) save(next)
    }

    fun reset() = save(null)

    fun isConnected(id: String) = holder.connections.keys.any { it.sourceId == id }

    /** 見えないまま音に効き続けないように、つながりも外す。 */
    fun hide(id: String) {
        val routes = holder.connections.keys.filter { it.sourceId == id }
        routes.forEach(holder::disconnect)
        if (routes.isNotEmpty()) holder.saveLastState()
        save(ids - id)
    }
}

@Composable
fun rememberShelf(sources: SourceRegistry, holder: PatchHolder, settings: Settings): Shelf {
    val song = holder.currentId.orEmpty()
    val shown = sources.shown
    val used = shown.map { it.id }
    val arranged = settings.arrangements[song]
    // つなぎ替えるたびに並びが動くと、線がどこから出たか分からなくなるので、曲を替えるまで保つ。
    val order = remember(song, arranged, used) {
        arranged ?: automaticOrder(used, placesOf(holder), setOf(sources.touchX.id, sources.touchY.id))
    }
    val ids = presentOrder(order, used, holder.connections.keys.mapTo(mutableSetOf()) { it.sourceId })
    var pages by remember { mutableIntStateOf(1) }
    val pager = rememberPagerState { pages }
    LaunchedEffect(song) { pager.scrollToPage(0) }
    return Shelf(ids, shown.filter { it.id !in ids }, arranged != null, pager, { pages = it }, holder) { settings.arrange(song, it) }
}

/** つながっているソースの、受け口の並びでの位置。この順に並べると、ラインが交わらない。 */
private fun placesOf(holder: PatchHolder) =
    holder.connections.keys.groupBy({ it.sourceId }) { it.destination.section.ordinal }.mapValues { it.value.average() }

/**
 * 長押しで持ち上げたセンサー。
 *
 * @param from 持ち上げた時の、部品の場所。
 * @param start 持ち上げた指の位置。
 */
private data class Carried(val id: String, val order: List<String>, val from: Rect, val start: Offset, val at: Offset, val isMoved: Boolean = false)

/**
 * センサーのメーター。左右に払うとページをめくり、長押しすると並べ替えるか隠せる。
 *
 * 並べていないものは、最後のボタンから足す。
 */
@Composable
fun SourcePages(
    shelf: Shelf,
    sources: SourceRegistry,
    wiring: Wiring,
    frame: LongState,
    anchors: Anchors,
    onEnable: (Source) -> Unit,
) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val byId = remember(sources) { sources.all.associateBy { it.id } }
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val pager = shelf.pager
    var carried by remember { mutableStateOf<Carried?>(null) }
    var menu by remember { mutableStateOf<Pair<String, Rect>?>(null) }
    val current by rememberUpdatedState(shelf)

    /** 並ぶ範囲の左上から数えた、今のページに見えている部品の場所。 */
    fun cellsInSight(): Map<String, Rect> {
        val area = anchors[Part.SourceArea] ?: return emptyMap()
        return (carried?.order ?: current.ids).mapNotNull { id ->
            anchors[Part.Cell(id)]?.translate(-area.topLeft)?.takeIf { it.center.x in 0f..area.width }?.let { id to it }
        }.toMap()
    }

    /** 指に一番近い部品の場所へ入れる。 */
    fun place(moving: Carried): Carried {
        val nearest = cellsInSight().minByOrNull { (_, cell) -> (cell.center - moving.at).getDistanceSquared() }?.key ?: return moving
        return moving.copy(order = moving.order.moved(moving.id, moving.order.indexOf(nearest)))
    }

    val holds = Modifier.pointerInput(anchors) {
        detectHolds(
            onHold = { at ->
                val (id, cell) = cellsInSight().entries.firstOrNull { at in it.value } ?: return@detectHolds false
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                wiring.close()
                carried = Carried(id, current.ids, cell, at, at)
                true
            },
            onMove = { at ->
                carried = carried?.let { before ->
                    val isMoved = before.isMoved || (at - before.start).getDistance() > viewConfiguration.touchSlop
                    before.copy(at = at, isMoved = isMoved).let { if (isMoved) place(it) else it }
                }
            },
            onEnd = { isDone ->
                carried?.let { last ->
                    if (isDone && last.isMoved) current.arrange(place(last).order) else if (isDone) menu = last.id to last.from
                }
                carried = null
            },
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().anchor(anchors, Part.SourceArea).then(holds)) {
        val narrowest = NarrowestCell * density.fontScale.coerceAtLeast(1f)
        val diameter = if (maxWidth > 400.dp) WideDial else NarrowDial
        val order = carried?.order ?: shelf.ids
        val hasAdder = shelf.others.isNotEmpty() || shelf.isArranged
        val count = (order.size + if (hasAdder) 1 else 0).coerceAtLeast(1)
        val rows = if (narrowest * count <= maxWidth) 1 else 2
        val most = if (maxWidth > 600.dp) PER_WIDE_PAGE else PER_PAGE
        val perPage = if (rows == 1) count else minOf(count, ((maxWidth / narrowest * rows).toInt() - 1).coerceIn(3, most))
        val pages = (count + perPage - 1) / perPage
        SideEffect { shelf.countPages(pages) }
        // 2 段の時は、半分ずつずらして、下の段のラインを上の段のすき間に通す。
        val step = maxWidth / (perPage + rows - 1)
        val cell = Modifier.width(step * rows - CellMargin)
        // どのページでも高さをそろえ、めくった時にパートが動かないようにする。
        var tallest by remember(maxWidth) { mutableStateOf(0.dp) }
        HorizontalPager(
            pager,
            Modifier.fillMaxWidth().heightIn(min = tallest),
            verticalAlignment = Alignment.Top,
            userScrollEnabled = pages > 1 && carried == null,
        ) { page ->
            Box(Modifier.fillMaxWidth().onSizeChanged { size -> tallest = maxOf(tallest, with(density) { size.height.toDp() }) }, Alignment.TopCenter) {
                Staggered(step, rows) {
                    for (id in order.drop(page * perPage).take(perPage)) key(id) {
                        val source = byId.getValue(id)
                        val actions = arrangingActions(shelf, id)
                        val isLifted = carried?.id == id
                        Meter(
                            source,
                            diameter,
                            wiring,
                            frame,
                            anchors,
                            onEnable,
                            cell.alpha(if (isLifted) 0f else 1f).semantics { customActions = actions },
                        )
                    }
                    if (hasAdder && page == pages - 1) Adder(shelf, diameter, cell)
                }
            }
        }
        carried?.let { lifted ->
            val source = byId.getValue(lifted.id)
            val moved = lifted.from.topLeft + lifted.at - lifted.start
            with(density) {
                Column(
                    Modifier.offset(moved.x.toDp(), moved.y.toDp()).width(lifted.from.width.toDp()).scale(1.12f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MeterDial(source, frame, diameter)
                    Text(source.displayName, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                }
            }
            val edge = with(density) { 28.dp.toPx() }
            val turn = when {
                !lifted.isMoved -> 0
                lifted.at.x < edge -> -1
                lifted.at.x > with(density) { maxWidth.toPx() } - edge -> 1
                else -> 0
            }
            LaunchedEffect(turn) {
                while (turn != 0) {
                    delay(TURN_MILLIS)
                    if (pager.currentPage + turn !in 0 until pages) break
                    pager.animateScrollToPage(pager.currentPage + turn)
                    carried = carried?.let(::place)
                }
            }
        }
        menu?.let { (id, place) ->
            with(density) {
                Box(Modifier.offset(place.left.toDp(), place.top.toDp()).size(place.width.toDp(), place.height.toDp())) {
                    DropdownMenu(expanded = true, onDismissRequest = { menu = null }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(hidingLabel(shelf, id)), color = Color.White) },
                            onClick = {
                                menu = null
                                shelf.hide(id)
                            },
                        )
                    }
                }
            }
        }
    }
    Box(Modifier.height(24.dp), Alignment.Center) {
        if (pager.pageCount > 1) {
            val spoken = stringResource(R.string.source_page, pager.currentPage + 1, pager.pageCount)
            Text(
                "${pager.currentPage + 1}/${pager.pageCount}",
                Modifier.semantics { contentDescription = spoken },
                QuietText,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private fun hidingLabel(shelf: Shelf, id: String) = if (shelf.isConnected(id)) R.string.source_unplug_hide else R.string.source_hide

/** 長押しでなぞれない、読み上げのための並べ替え。 */
@Composable
private fun arrangingActions(shelf: Shelf, id: String): List<CustomAccessibilityAction> {
    val index = shelf.ids.indexOf(id)
    fun action(label: String, act: () -> Unit) = CustomAccessibilityAction(label) {
        act()
        true
    }
    return listOfNotNull(
        action(stringResource(R.string.move_earlier)) { shelf.arrange(shelf.ids.moved(id, index - 1)) }.takeIf { index > 0 },
        action(stringResource(R.string.move_later)) { shelf.arrange(shelf.ids.moved(id, index + 1)) }.takeIf { index < shelf.ids.lastIndex },
        action(stringResource(hidingLabel(shelf, id))) { shelf.hide(id) },
    )
}

/** 並べていないセンサーを足す。メーターと同じ大きさで、並びの最後に置く。 */
@Composable
private fun Adder(shelf: Shelf, diameter: Dp, modifier: Modifier) {
    var isOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pager = shelf.pager
    Box(modifier.clip(ItemShape).clickable(role = Role.Button) { isOpen = true }, Alignment.TopCenter) {
        Box(Modifier.size(diameter).border(1.5.dp, MarkLine, CircleShape), Alignment.Center) {
            Symbol(Symbols.Add, R.string.source_add, tint = Color.White)
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) {
            for (source in shelf.others) {
                DropdownMenuItem(
                    text = { Text(source.displayName, color = Color.White) },
                    onClick = {
                        isOpen = false
                        shelf.arrange(shelf.ids + source.id)
                    },
                )
            }
            if (shelf.isArranged) {
                if (shelf.others.isNotEmpty()) HorizontalDivider(color = QuietLine)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.source_order_reset), color = QuietText) },
                    onClick = {
                        isOpen = false
                        shelf.reset()
                        scope.launch { pager.animateScrollToPage(0) }
                    },
                )
            }
        }
    }
}

@Composable
private fun Meter(
    source: Source,
    diameter: Dp,
    wiring: Wiring,
    frame: LongState,
    anchors: Anchors,
    onEnable: (Source) -> Unit,
    modifier: Modifier,
) {
    val focus = wiring.sourceId
    SourceMeter(
        source,
        frame,
        diameter,
        anchors,
        onEnable = { onEnable(source) },
        onSelect = { wiring.select(source.id) },
        isSelected = source.id == focus,
        modifier.alpha(if (focus == null || focus == source.id) 1f else ASIDE_ALPHA).drawsWire(source.id, wiring, anchors),
    )
}

/**
 * どの部品の上でも、長押しから先のなぞりを、部品より先に受け取る。
 *
 * ページをめくっても指を追えるように、部品ではなく、並ぶ範囲の全体で見る。
 *
 * @param onHold 持ち上げるものがなければ false。
 * @param onEnd 指を離して終わったら true。
 */
private suspend fun PointerInputScope.detectHolds(onHold: (Offset) -> Boolean, onMove: (Offset) -> Unit, onEnd: (Boolean) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val isCancelled = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var isHeld = true
        while (isHeld) {
            val change = awaitPointerEvent().changes.singleOrNull()
            isHeld = change != null && change.pressed && !change.isConsumed && (change.position - down.position).getDistance() <= viewConfiguration.touchSlop
        }
        true
    }
    if (isCancelled != null || !onHold(down.position)) return@awaitEachGesture
    var isDone = false
    try {
        while (!isDone) {
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            changes.forEach { it.consume() }
            val change = changes.firstOrNull { it.id == down.id } ?: break
            if (change.pressed) onMove(change.position) else isDone = true
        }
    } finally {
        onEnd(isDone)
    }
}

/** 左から [step] ずつずらし、[rows] 段に順に置く。どの段も同じ高さにする。 */
@Composable
private fun Staggered(step: Dp, rows: Int, content: @Composable () -> Unit) = Layout(content) { measurables, _ ->
    val items = measurables.map { it.measure(Constraints()) }
    val height = items.maxOfOrNull { it.height } ?: 0
    val gap = 6.dp.roundToPx()
    layout((step * (items.size + rows - 1)).roundToPx(), height * rows + gap * (rows - 1)) {
        items.forEachIndexed { i, item ->
            val center = step.toPx() * (i + rows / 2f)
            item.place((center - item.width / 2f).roundToInt(), (height + gap) * (i % rows))
        }
    }
}

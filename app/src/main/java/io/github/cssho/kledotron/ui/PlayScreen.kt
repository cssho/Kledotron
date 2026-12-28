package io.github.cssho.kledotron.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.patch.sectionLevel
import io.github.cssho.kledotron.show.ShowPicture
import io.github.cssho.kledotron.show.ShowRenderer
import io.github.cssho.kledotron.show.ShowSize
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.delay

/** 名前と隣の間に、少なくとも残す幅。すき間を、下の段のラインが通る。 */
private val CellMargin = 10.dp
/** ラインが横に渡る場所の高さ。 */
private val BusHeight = 56.dp
private val NarrowDial = 38.dp
private val WideDial = 46.dp
private val NarrowestCell = 68.dp

/** 枠の明るさの刻み。これより小さい変化は見えないので、描き直さない。 */
private const val PORT_STEPS = 50
/** 何も届いていない受け口の、枠の明るさ。 */
private const val QUIET_PORT = 0.22f

private const val FADE_MILLIS = 600

/** 横長の画面で、右側の操作に使う幅の割合。 */
const val WIDE_CONTROLS = 0.36f
/** 横長の画面での、画面の高さに対する絵の幅の割合。 */
private const val WIDE_PICTURE = 0.875f
/** なぞれる範囲と、周りの操作の間。 */
private val PadMargin = 14.dp
/** 縦画面で、操作より上のどこに絵の中心を置くか。上には曲名があるので、少し下げる。 */
private const val PICTURE_CENTER = 0.54f

/**
 * しばらく触らないと、操作を隠して絵だけにする。触れば戻る。
 *
 * @param isReady 演奏中で、隠しても困らない時。
 */
class Rest(private val isTouched: MutableState<Boolean>, private val touches: MutableIntState, private val resting: State<Boolean>) {
    val isResting get() = resting.value

    /** どこを触っても気づけるように、部品より先に見る。 */
    val watching = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            // 見えない操作やパッドを、うっかり動かさないように、戻すためのタッチは離すまで効かせない。
            val onlyWakes = resting.value
            if (onlyWakes) down.consume()
            isTouched.value = true
            touches.intValue++
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (onlyWakes) event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                isTouched.value = false
            }
        }
    }
}

/** @param seconds 操作を隠すまでの秒数。0 なら隠さない。 */
@Composable
fun rememberRest(isReady: Boolean, seconds: Int): Rest {
    val isTouched = remember { mutableStateOf(false) }
    val touches = remember { mutableIntStateOf(0) }
    val resting = remember { mutableStateOf(false) }
    val rest = remember { Rest(isTouched, touches, resting) }
    val context = LocalContext.current
    val accessibility = LocalAccessibilityManager.current
    // 一覧などを開いている間は、後ろで隠さない。
    val isFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(isReady, seconds, isFocused, isTouched.value, touches.intValue) {
        resting.value = false
        if (!isReady || seconds == 0 || !isFocused || isTouched.value) return@LaunchedEffect
        // 画面の読み上げでは、触らずに操作を探すので隠さない。
        if (context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) return@LaunchedEffect
        // 「操作する時間」を長くしている端末では、それに従う。
        val millis = seconds * 1000L
        delay(accessibility?.calculateRecommendedTimeoutMillis(millis, containsControls = true) ?: millis)
        resting.value = true
    }
    return rest
}

/**
 * 操作の後ろに敷く、音に合わせて動く絵。操作と重なる側は、文字が読めるように暗くする。
 *
 * @param headerBottom 曲名などの下端。なぞれる範囲は、ここから始まる。
 * @param controlsTop 縦画面で、操作が始まる高さ。まだ分からない時は 0。
 * @param showsPosition なぞって決めた今の位置を、絵の上に示すか。
 */
@Composable
fun BoxWithConstraintsScope.Backdrop(
    renderer: ShowRenderer,
    sources: SourceRegistry,
    isWide: Boolean,
    isResting: Boolean,
    headerBottom: Dp,
    controlsTop: Dp,
    showsPosition: Boolean,
) {
    val motion = tween<Float>(FADE_MILLIS)
    val rested by animateFloatAsState(if (isResting) 1f else 0f, motion, label = "rest")
    val top by animateDpAsState(if (controlsTop > 0.dp) controlsTop else maxHeight * 0.6f, tween(250), label = "top")
    val area = maxWidth * (1f - WIDE_CONTROLS)
    val width = if (isWide) minOf(area, maxHeight * WIDE_PICTURE) else maxWidth
    val height = width * ShowSize.height / ShowSize.width
    val left = if (isWide) lerp((area - width) / 2, (maxWidth - width) / 2, rested) else 0.dp
    val center = if (isWide) maxHeight / 2 else lerp(top * PICTURE_CENTER, maxHeight / 2, rested)
    val pictureTop = center - height / 2
    // なぞれる範囲。端まで動かしても、今の位置の点が操作や曲名に隠れないようにする。
    val padTop = headerBottom + PadMargin
    val padBottom = maxOf(padTop + PadMargin, if (isWide) maxHeight - PadMargin * 2 else top - PadMargin)
    SideEffect { renderer.reach = (padTop - pictureTop) / height..(padBottom - pictureTop) / height }
    // 絵は画面より縦に長いので、はみ出す大きさのまま置く。
    Box(Modifier.matchParentSize().clipToBounds()) {
        ShowPicture(
            renderer,
            sources,
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(left, pictureTop).requiredSize(width, height),
        )
    }
    if (isWide) {
        // 絵の左右の端が、切れて見えないようにする。
        val from = left / maxWidth
        val to = (left + width) / maxWidth
        val soft = (to - from) * 0.14f
        val sides = Brush.horizontalGradient(
            from to Color.Black,
            from + soft to Color.Transparent,
            to - soft to Color.Transparent,
            to to Color.Black,
        )
        Box(Modifier.matchParentSize().background(sides))
    } else {
        val at = top / maxHeight
        val shade = Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.75f),
            0.14f to Color.Transparent,
            at - 0.12f to Color.Transparent,
            at + 0.03f to Color.Black.copy(alpha = 0.84f),
            at + 0.2f to Color.Black,
        )
        Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - rested }.background(shade))
    }
    if (showsPosition) {
        Resting(!isResting) {
            TouchPosition(sources, Modifier.offset(left, padTop).requiredSize(width, padBottom - padTop))
        }
    }
}

/** なぞって決めた今の位置。指を離しても、音にはこの位置が効き続ける。 */
@Composable
private fun TouchPosition(sources: SourceRegistry, modifier: Modifier) = GlowCanvas(
    changes = {
        sources.touchX.position
        sources.touchY.position
    },
    modifier,
    isLayered = true,
) {
    val size = scope.size
    val point = Offset(sources.touchX.position * size.width, (1f - sources.touchY.position) * size.height)
    line(Offset(point.x, 0f), Offset(point.x, size.height), UserColor, 0.3f, 1.dp)
    line(Offset(0f, point.y), Offset(size.width, point.y), UserColor, 0.3f, 1.dp)
    dot(point, with(scope) { 7.dp.toPx() }, UserColor)
}

/** 操作を、[isShown] に合わせてふわりと出し入れする。隠れている間は、部品も動きも止める。 */
@Composable
fun Resting(isShown: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(
    isShown,
    enter = fadeIn(tween(150)),
    exit = fadeOut(tween(FADE_MILLIS)),
) { content() }

/**
 * 上から、広げている間だけ並べるソース、パートの受け口、ライン、ソース、つまみ。つなぐ操作の間は、つまみの所に面を重ねる。
 *
 * 引き出しを開いている間は、受け口より下を [sheet] に替える。[footer] は、その中の一番下にも置く。
 */
@Composable
fun PlayControls(
    sources: SourceRegistry,
    holder: PatchHolder,
    wiring: Wiring,
    drawer: Drawer,
    available: Dp,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    onEnable: (Source) -> Unit,
    modifier: Modifier = Modifier,
    sheet: @Composable (Sheet) -> Unit,
    footer: @Composable () -> Unit,
) {
    val anchors = remember { Anchors() }
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val raised = rememberRaised(showsAll, sources, holder)
    val opened = drawer.sheet
    if (opened != null) {
        // 受け口の間などに触れた時に、後ろの絵をなぞったことにしない。
        Column(modifier.pointerInput(Unit) { detectTapGestures {} }) {
            Ports(sources, holder, wiring, drawer, isPlaying, frame, anchors)
            sheet(opened)
        }
        return
    }
    val density = LocalDensity.current
    val routes = rememberPlayRoutes(anchors, sources, holder, wiring)
    // 線を押すと、そのつながりを開く。何もない所を押すと、選ぶのをやめる。
    val picksLines = Modifier.pointerInput(anchors, wiring) {
        detectTapGestures { at ->
            val link = linkNear(at, routes.value, LineReach.toPx())
            if (link != null) wiring.open(link) else wiring.close()
        }
    }
    Box(modifier.anchor(anchors, Part.Surface).then(picksLines)) {
        // 文字が読めるように、ラインは一番下に敷く。
        PlayLines(routes.value, anchors, sources, holder, wiring, isPlaying, frame, animationFrame, Modifier.matchParentSize())
        Column {
            if (raised.sources.isNotEmpty()) {
                RaisedMeters(raised, wiring, frame, anchors, onEnable)
                Spacer(Modifier.height(BusHeight))
            }
            Ports(sources, holder, wiring, drawer, isPlaying, frame, anchors)
            Column(Modifier.onSizeChanged { drawer.fitTo(with(density) { it.height.toDp() }, available) }) {
                Spacer(Modifier.height(BusHeight))
                Meters(sources, holder, wiring, frame, anchors, onEnable, raised.sources, showsAll) {
                    wiring.close()
                    showsAll = !showsAll
                }
                Box(Modifier.padding(top = 12.dp)) {
                    // 長押しから引いている途中でも指を追えるように、隠さず後ろに残す。
                    Column {
                        MacroKnobs(sources.macros, holder, anchors, wiring)
                        footer()
                    }
                    val source = sources.all.firstOrNull { it.id == wiring.sourceId }
                    if (source != null) WiringPanel(wiring, holder, source, Modifier.matchParentSize().growsUpward())
                }
            }
        }
    }
}

/** 収まらない分は、上へはみ出させる。引いている間に、狙っているパートを動かさないため。 */
private fun Modifier.growsUpward() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
    layout(placeable.width, constraints.maxHeight) { placeable.place(0, constraints.maxHeight - placeable.height) }
}

/** 線を押したとみなす、線からの距離。 */
private val LineReach = 16.dp
/** 受け口から外れていても、そこで離したとみなす距離。 */
private val PortReach = 20.dp

private fun Density.portsOf(anchors: Anchors) = Section.entries.mapNotNull { section -> anchors[Part.Port(section)]?.let { section to it } }.toMap()

/** 受け口の方へなぞると、線を引く。横へは、並びを送る操作に譲る。 */
private fun Modifier.drawsWire(id: String, wiring: Wiring, anchors: Anchors, isRaised: Boolean) = pointerInput(id, wiring, anchors, isRaised) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> if (over > 0f == isRaised) change.consume() } ?: return@awaitEachGesture
        val corner = anchors[Part.Cell(id)]?.topLeft ?: return@awaitEachGesture
        wiring.startDrag(id, corner + start.position)
        var isDone = false
        try {
            isDone = drag(start.id) {
                wiring.dragTo(corner + it.position, portsOf(anchors), PortReach.toPx())
                it.consume()
            }
        } finally {
            if (isDone) wiring.endDrag() else wiring.close()
        }
    }
}

/** なぞると値が変わるつまみから線を引くための、長押し。 */
@Composable
fun Modifier.drawsWireAfterLongPress(id: String, wiring: Wiring, anchors: Anchors): Modifier {
    val haptics = LocalHapticFeedback.current
    return anchor(anchors, Part.Cell(id)).pointerInput(id, wiring, anchors) {
        fun at(position: Offset) = (anchors[Part.Cell(id)]?.topLeft ?: Offset.Zero) + position
        detectDragGesturesAfterLongPress(
            onDragStart = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                wiring.startDrag(id, at(it))
            },
            onDragEnd = wiring::endDrag,
            onDragCancel = wiring::close,
        ) { change, _ ->
            change.consume()
            wiring.dragTo(at(change.position), portsOf(anchors), PortReach.toPx())
        }
    }
}

private val PortGap = 8.dp
/** 受け口の文字と枠の間に、少なくとも空ける幅。 */
private val PortMargin = 6.dp
/** ほかのソースを選んでいる間の、部品の濃さ。 */
private const val ASIDE_ALPHA = 0.35f

/** 音のパートの受け口。届いている変調が大きいほど、枠が明るくなる。 */
@Composable
private fun Ports(
    sources: SourceRegistry,
    holder: PatchHolder,
    wiring: Wiring,
    drawer: Drawer,
    isPlaying: Boolean,
    frame: LongState,
    anchors: Anchors,
) {
    val byId = remember(sources) { sources.all.associateBy { it.id } }
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    // まだ使っていないサンプルを足す間も、どこを編集しているかを見せる。
    val sections = Section.entries.filter { it in holder.sections || it == drawer.section }
    val names = sections.map { stringResource(it.label) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widths = with(LocalDensity.current) {
            names.map { measurer.measure(it, style, maxLines = 1).size.width.toDp() + PortMargin * 2 }
        }
        val share = (maxWidth - PortGap * (names.size - 1)) / names.size
        // 同じ幅で収まらない細い画面では、文字の長さに合わせて分ける。
        val isEven = widths.all { it <= share }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(PortGap)) {
            sections.forEachIndexed { index, section ->
                val level by remember(isPlaying, section) {
                    derivedStateOf {
                        if (!isPlaying) return@derivedStateOf 0
                        frame.longValue
                        val level = holder.patch.sectionLevel(section) { byId[it]?.contribution ?: 0f }
                        (level * PORT_STEPS).roundToInt()
                    }
                }
                val chosen = sources.all.firstOrNull { it.id == wiring.sourceId }
                val isTarget = chosen != null && section == (wiring.target ?: wiring.section)
                val isEdited = section == drawer.section
                val port = Modifier
                    .weight(if (isEven) 1f else widths[index].value)
                    .anchor(anchors, Part.Port(section))
                    .clip(ItemShape)
                    .background(
                        when {
                            isTarget -> chosen.origin.color.copy(alpha = 0.22f)
                            isEdited -> SelectedFill
                            else -> Color.Black.copy(alpha = 0.5f)
                        },
                    )
                    .clickable(role = Role.Button) { if (chosen != null) wiring.open(section) else drawer.toggle(section) }
                    .semantics { selected = isEdited }
                Box(port, Alignment.Center) {
                    // 入ってくる線と同じ光り方にする。
                    GlowCanvas(changes = { level }, Modifier.matchParentSize(), isLayered = true) {
                        if (isTarget) return@GlowCanvas frame(10.dp, chosen.origin.color, 1f, 2.dp, MERGED_HALO)
                        if (isEdited) return@GlowCanvas frame(10.dp, Color.White, 1f, 2.dp, halo = 0f)
                        // 選んでいる間は、押せることが分かるように、どの枠も持ち上げる。
                        val least = if (chosen != null) 0.6f else QUIET_PORT
                        val strength = least + (1f - least) * sqrt(level.toFloat() / PORT_STEPS)
                        frame(10.dp, MergedColor, strength, MergedWidth, MERGED_HALO)
                    }
                    Text(
                        names[index],
                        Modifier.padding(PortMargin, 10.dp),
                        color = Color.White,
                        maxLines = 1,
                        style = style,
                        // 文字を大きくしている端末では、枠に収まるまで縮める。
                        autoSize = TextAutoSize.StepBased(8.sp, style.fontSize, 0.5.sp),
                    )
                }
            }
        }
    }
}

/**
 * 広げている間に、受け口の上へ並べるソース。
 *
 * @param sources 受け口に近い段から順に入れる。
 * @param aims つながっているものの、つなぎ先の横の位置(0〜1)。
 */
private class Raised(val sources: List<Source>, val aims: Map<Source, Float>)

@Composable
private fun rememberRaised(isOpen: Boolean, sources: SourceRegistry, holder: PatchHolder): Raised {
    val shown = sources.shown
    // つなぎ替えるたびに並びが動くと、線がどこから出たか分からなくなるので、広げた時の並びを保つ。
    return remember(isOpen, holder.currentId, shown) {
        if (!isOpen) return@remember Raised(emptyList(), emptyMap())
        val placeOf = placesOf(holder)
        val ports = Section.entries.filter { it in holder.sections }
        val aims = shown.filter { sources.isTouch(it) && it.id in placeOf }.associateWith { source ->
            val sections = holder.connections.keys.filter { it.sourceId == source.id }.map { it.destination.section }
            ((sections.map(ports::indexOf).average() + 0.5) / ports.size).toFloat()
        }
        // 線があるものを、受け口のすぐ上に置く。
        val listed = shown.filter { sources.isTouch(it) || it.id !in placeOf }.sortedBy { placeOf[it.id] ?: if (sources.isTouch(it)) 100.0 else 200.0 }
        Raised(listed, aims)
    }
}

/** つながっているソースの、受け口の並びでの位置。この順に並べると、ラインが交わらない。 */
private fun placesOf(holder: PatchHolder) =
    holder.connections.keys.groupBy({ it.sourceId }) { it.destination.section.ordinal }.mapValues { it.value.average() }

private fun SourceRegistry.isTouch(source: Source) = source == touchX || source == touchY

/** 普段は隠しているソース。受け口の上に置き、下のソースと線が交わらないようにする。 */
@Composable
private fun RaisedMeters(raised: Raised, wiring: Wiring, frame: LongState, anchors: Anchors, onEnable: (Source) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().anchor(anchors, Part.RaisedArea)) {
        val columns = (maxWidth / narrowestCell()).toInt().coerceIn(2, 5)
        val diameter = dialFor(maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in raised.sources.chunked(columns).asReversed()) {
                Row(Modifier.fillMaxWidth()) {
                    for (source in placeAbovePorts(row, raised.aims, columns)) {
                        if (source == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            key(source.id) {
                                Meter(source, diameter, wiring, frame, anchors, onEnable, isRaised = true, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }

/** 文字を大きくしている端末でも、名前が収まる幅。 */
@Composable
private fun narrowestCell() = NarrowestCell * LocalDensity.current.fontScale.coerceAtLeast(1f)

private fun dialFor(width: Dp) = if (width > 400.dp) WideDial else NarrowDial

@Composable
private fun Meter(
    source: Source,
    diameter: Dp,
    wiring: Wiring,
    frame: LongState,
    anchors: Anchors,
    onEnable: (Source) -> Unit,
    isRaised: Boolean,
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
        modifier.alpha(if (focus == null || focus == source.id) 1f else ASIDE_ALPHA).drawsWire(source.id, wiring, anchors, isRaised),
    )
}

/**
 * 今の曲につながっているソース。絵を隠さないように、ほかは最後のボタンを押した時だけ、受け口の上に並べる。
 *
 * @param raised 受け口の上に並べているソース。
 */
@Composable
private fun Meters(
    sources: SourceRegistry,
    holder: PatchHolder,
    wiring: Wiring,
    frame: LongState,
    anchors: Anchors,
    onEnable: (Source) -> Unit,
    raised: List<Source>,
    isOpen: Boolean,
    onToggle: () -> Unit,
) {
    // タッチの値は絵の上の点で見えているので、つなぎ先を変えたい時だけ見えればよい。
    val listed = sources.shown.filterNot(sources::isTouch)
    val placeOf = placesOf(holder)
    val shown = listed
        // 最後の 1 本を外した直後に、選んでいるソースが並びから消えないようにする。
        .filter { if (isOpen) it !in raised else it.id in placeOf || it.id == wiring.sourceId }
        .sortedBy { placeOf[it.id] ?: Double.MAX_VALUE }
    val hasOthers = isOpen || shown.size < sources.shown.size
    BoxWithConstraints(Modifier.fillMaxWidth().anchor(anchors, Part.SourceArea)) {
        val narrowest = narrowestCell()
        val diameter = dialFor(maxWidth)
        val count = shown.size + if (hasOthers) 1 else 0
        val rows = if (narrowest * count <= maxWidth) 1 else 2
        // 2 段の時は、半分ずつずらして、下の段のラインを上の段のすき間に通す。
        val step = maxOf(maxWidth / (count + rows - 1).coerceAtLeast(1), narrowest / rows)
        val overflows = step * (count + rows - 1) > maxWidth + 1.dp
        Box(Modifier.horizontalScroll(rememberScrollState(), enabled = overflows)) {
            Staggered(step, rows) {
                val cell = Modifier.width(step * rows - CellMargin)
                for (source in shown) key(source.id) {
                    Meter(source, diameter, wiring, frame, anchors, onEnable, isRaised = false, cell)
                }
                if (hasOthers) MoreButton(isOpen, diameter, onToggle, cell)
            }
        }
    }
}

/** つながっていないソースを出し入れする。メーターと同じ大きさで、並びの最後に置く。 */
@Composable
private fun MoreButton(isOpen: Boolean, diameter: Dp, onClick: () -> Unit, modifier: Modifier) =
    Box(modifier.clip(ItemShape).clickable(role = Role.Button, onClick = onClick), Alignment.TopCenter) {
        Box(Modifier.size(diameter).border(1.5.dp, MarkLine, CircleShape), Alignment.Center) {
            // 受け口の上へ広がるので、閉じている時に上を向ける。
            if (isOpen) Symbol(Symbols.ChevronDown, R.string.sources_less, tint = Color.White) else Symbol(Symbols.ChevronUp, R.string.sources_more, tint = Color.White)
        }
    }

/** 左から [step] ずつずらし、[rows] 段に順に置く。 */
@Composable
private fun Staggered(step: Dp, rows: Int, content: @Composable () -> Unit) = Layout(content) { measurables, _ ->
    val items = measurables.map { it.measure(Constraints()) }
    val heights = List(rows) { row -> items.filterIndexed { i, _ -> i % rows == row }.maxOfOrNull { it.height } ?: 0 }
    val gap = 6.dp.roundToPx()
    val width = (step * (items.size + rows - 1)).roundToPx()
    layout(width, heights.sum() + gap * (rows - 1)) {
        items.forEachIndexed { i, item ->
            val center = step.toPx() * (i + rows / 2f)
            val row = i % rows
            item.place((center - item.width / 2f).roundToInt(), heights.take(row).sum() + gap * row)
        }
    }
}

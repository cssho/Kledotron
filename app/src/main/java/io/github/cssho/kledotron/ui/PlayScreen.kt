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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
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

/** 触らない間も演奏している時に、操作を隠すまでの時間。 */
private const val REST_MILLIS = 10_000L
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

@Composable
fun rememberRest(isReady: Boolean): Rest {
    val isTouched = remember { mutableStateOf(false) }
    val touches = remember { mutableIntStateOf(0) }
    val resting = remember { mutableStateOf(false) }
    val rest = remember { Rest(isTouched, touches, resting) }
    val context = LocalContext.current
    val accessibility = LocalAccessibilityManager.current
    // 一覧などを開いている間は、後ろで隠さない。
    val isFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(isReady, isFocused, isTouched.value, touches.intValue) {
        resting.value = false
        if (!isReady || !isFocused || isTouched.value) return@LaunchedEffect
        // 画面の読み上げでは、触らずに操作を探すので隠さない。
        if (context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) return@LaunchedEffect
        // 「操作する時間」を長くしている端末では、それに従う。
        delay(accessibility?.calculateRecommendedTimeoutMillis(REST_MILLIS, containsControls = true) ?: REST_MILLIS)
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

/** 上から、パートの受け口、ライン、ソース、つまみ。 */
@Composable
fun PlayControls(
    sources: SourceRegistry,
    holder: PatchHolder,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    onEnable: (Source) -> Unit,
    modifier: Modifier = Modifier,
) {
    val anchors = remember { Anchors() }
    Box(modifier.anchor(anchors, Part.Surface)) {
        // 文字が読めるように、ラインは一番下に敷く。
        PlayLines(anchors, sources, holder, isPlaying, frame, animationFrame, Modifier.matchParentSize())
        Column {
            Ports(sources, holder, isPlaying, frame, anchors)
            Spacer(Modifier.height(BusHeight))
            Meters(sources, holder, frame, anchors, onEnable)
            MacroKnobs(sources.macros, holder, anchors, Modifier.padding(top = 12.dp))
        }
    }
}

private val PortGap = 8.dp
/** 受け口の文字と枠の間に、少なくとも空ける幅。 */
private val PortMargin = 6.dp

/** 音のパートの受け口。届いている変調が大きいほど、枠が明るくなる。 */
@Composable
private fun Ports(
    sources: SourceRegistry,
    holder: PatchHolder,
    isPlaying: Boolean,
    frame: LongState,
    anchors: Anchors,
) {
    val byId = remember(sources) { sources.all.associateBy { it.id } }
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val names = holder.sections.map { stringResource(it.label) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widths = with(LocalDensity.current) {
            names.map { measurer.measure(it, style, maxLines = 1).size.width.toDp() + PortMargin * 2 }
        }
        val share = (maxWidth - PortGap * (names.size - 1)) / names.size
        // 同じ幅で収まらない細い画面では、文字の長さに合わせて分ける。
        val isEven = widths.all { it <= share }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(PortGap)) {
            holder.sections.forEachIndexed { index, section ->
                val level by remember(isPlaying, section) {
                    derivedStateOf {
                        if (!isPlaying) return@derivedStateOf 0
                        frame.longValue
                        val level = holder.patch.sectionLevel(section) { byId[it]?.contribution ?: 0f }
                        (level * PORT_STEPS).roundToInt()
                    }
                }
                Box(Modifier.weight(if (isEven) 1f else widths[index].value).anchor(anchors, Part.Port(section)), Alignment.Center) {
                    // 入ってくる線と同じ光り方にする。
                    GlowCanvas(changes = { level }, Modifier.matchParentSize(), isLayered = true) {
                        val strength = QUIET_PORT + (1f - QUIET_PORT) * sqrt(level.toFloat() / PORT_STEPS)
                        frame(8.dp, MergedColor, strength, MergedWidth, MERGED_HALO)
                    }
                    Text(
                        names[index],
                        Modifier.padding(PortMargin, 6.dp),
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

/** 今の曲につながっているソース。絵を隠さないように、ほかは「ほか」を押した時だけ並べる。 */
@Composable
private fun Meters(
    sources: SourceRegistry,
    holder: PatchHolder,
    frame: LongState,
    anchors: Anchors,
    onEnable: (Source) -> Unit,
) {
    var showsAll by rememberSaveable { mutableStateOf(false) }
    // タッチは、絵をなぞることで見えている。
    val listed = sources.shown.filter { it != sources.touchX && it != sources.touchY }
    // 受け口の順に並べると、ラインが交わらない。
    val placeOf = holder.connections.keys.groupBy({ it.sourceId }) { it.destination.section.ordinal }.mapValues { it.value.average() }
    val (used, others) = listed.partition { it.id in placeOf }
    val shown = used.sortedBy { placeOf.getValue(it.id) }
    BoxWithConstraints(Modifier.fillMaxWidth().anchor(anchors, Part.SourceArea)) {
        val narrowest = NarrowestCell * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val diameter = if (maxWidth > 400.dp) WideDial else NarrowDial
        val count = shown.size + if (others.isEmpty()) 0 else 1
        val rows = if (narrowest * count <= maxWidth) 1 else 2
        // 2 段の時は、半分ずつずらして、下の段のラインを上の段のすき間に通す。
        val step = maxOf(maxWidth / (count + rows - 1).coerceAtLeast(1), narrowest / rows)
        val columns = (maxWidth / narrowest).toInt().coerceIn(2, 5)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                Staggered(step, rows) {
                    val cell = Modifier.width(step * rows - CellMargin)
                    for (source in shown) key(source.id) {
                        SourceMeter(source, frame, diameter, anchors, { onEnable(source) }, cell)
                    }
                    if (others.isNotEmpty()) MoreButton(showsAll, diameter, onClick = { showsAll = !showsAll }, cell)
                }
            }
            // つながっていないものはラインがないので、下に段を足して全部並べる。
            if (showsAll) for (row in others.chunked(columns)) {
                Row(Modifier.fillMaxWidth()) {
                    for (source in row) SourceMeter(source, frame, diameter, anchors, { onEnable(source) }, Modifier.weight(1f))
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** つながっていないソースを出し入れする。メーターと同じ大きさで、並びの最後に置く。 */
@Composable
private fun MoreButton(isOpen: Boolean, diameter: Dp, onClick: () -> Unit, modifier: Modifier) = Column(
    modifier.clip(ItemShape).clickable(role = Role.Button, onClick = onClick),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Canvas(Modifier.size(diameter)) {
        val stroke = 1.5.dp.toPx()
        val reach = size.width * 0.17f
        drawCircle(MarkLine, size.width / 2 - stroke, style = Stroke(stroke))
        drawLine(Color.White, center - Offset(reach, 0f), center + Offset(reach, 0f), stroke)
        if (!isOpen) drawLine(Color.White, center - Offset(0f, reach), center + Offset(0f, reach), stroke)
    }
    Text(
        stringResource(if (isOpen) R.string.sources_less else R.string.sources_more),
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
    )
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

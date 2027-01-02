package io.github.cssho.kledotron.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import io.github.cssho.kledotron.Settings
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

/** ラインが横に渡る場所の高さ。 */
private val BusHeight = 56.dp
/** つまみの線は 3 本にまとまるので、低くてよい。 */
private val KnobBusHeight = 40.dp

/** 枠の明るさの刻み。これより小さい変化は見えないので、描き直さない。 */
private const val PORT_STEPS = 50
/** 何も届いていない受け口の、枠の明るさ。 */
private const val QUIET_PORT = 0.22f

/** 横長の画面で、右側の操作に使う幅の割合。 */
private const val WIDE_CONTROLS = 0.36f
/** 横向きのスマホでも、パートの名前が読める幅。 */
private val LeastControls = 328.dp

/** 横長の画面で、右側の操作に使う幅。 */
fun wideControls(total: Dp) = maxOf(total * WIDE_CONTROLS, minOf(LeastControls, total / 2))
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
 * @param footerTop 横向きのスマホで、絵の下に置く並びの上端。なければ 0。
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
    footerTop: Dp,
    showsPosition: Boolean,
) {
    val motion = tween<Float>(SLOW_MILLIS)
    val rested by animateFloatAsState(if (isResting) 1f else 0f, motion, label = "rest")
    val top by animateDpAsState(if (controlsTop > 0.dp) controlsTop else maxHeight * 0.6f, tween(MOVE_MILLIS), label = "top")
    val area = maxWidth - wideControls(maxWidth)
    val width = if (isWide) minOf(area, maxHeight * WIDE_PICTURE) else maxWidth
    val height = width * ShowSize.height / ShowSize.width
    val left = if (isWide) lerp((area - width) / 2, (maxWidth - width) / 2, rested) else 0.dp
    val center = if (isWide) maxHeight / 2 else lerp(top * PICTURE_CENTER, maxHeight / 2, rested)
    val pictureTop = center - height / 2
    // なぞれる範囲。端まで動かしても、今の位置の点が操作や曲名に隠れないようにする。
    val padTop = headerBottom + PadMargin
    val lowest = when {
        !isWide -> top - PadMargin
        footerTop > 0.dp -> footerTop - PadMargin
        else -> maxHeight - PadMargin * 2
    }
    val padBottom = maxOf(padTop + PadMargin, lowest)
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
        if (footerTop > 0.dp) {
            // 絵に重なるボタンが読めるようにする。
            val from = (footerTop - PadMargin * 2) / maxHeight
            val shade = Brush.verticalGradient(from to Color.Transparent, footerTop / maxHeight to Color.Black.copy(alpha = 0.7f), 1f to Color.Black)
            Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - rested }.background(shade))
        }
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
    enter = fadeIn(tween(QUICK_MILLIS)),
    exit = fadeOut(tween(SLOW_MILLIS)),
) { content() }

/**
 * 上から、つまみ、パートの受け口、センサー。受け口を上下で挟み、つまみの線は上から、センサーの線は下から入れる。
 *
 * つなぐ操作の面は、線をふさがないように、センサーをつなぐ時はつまみに、つまみをつなぐ時はセンサーに重ねる。
 *
 * 引き出しを開いている間は、受け口より下を [sheet] に替える。[footer] は、その中の一番下にも置く。
 *
 * 画面に収まらない時は [scroll] で送る。停止などの [footer] は送らず、いつも見えるようにする。
 */
@Composable
fun PlayControls(
    sources: SourceRegistry,
    holder: PatchHolder,
    settings: Settings,
    wiring: Wiring,
    drawer: Drawer,
    available: Dp,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    onEnable: (Source) -> Unit,
    scroll: ScrollState,
    places: GuidePlaces,
    modifier: Modifier = Modifier,
    sheet: @Composable (Sheet) -> Unit,
    footer: (@Composable () -> Unit)?,
) {
    val anchors = remember { Anchors() }
    val shelf = rememberShelf(sources, holder, settings)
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
    // 重ねる面の後ろから、つまみやセンサーの端がのぞかないようにする。
    var knobsHeight by remember { mutableStateOf(0.dp) }
    var pagesHeight by remember { mutableStateOf(0.dp) }
    val routes = rememberPlayRoutes(anchors, sources, holder, wiring)
    // 線を押すと、そのつながりを開く。何もない所を押すと、選ぶのをやめる。
    val picksLines = Modifier.pointerInput(anchors, wiring) {
        detectTapGestures { at ->
            val link = linkNear(at, routes.value, LineReach.toPx())
            if (link != null) wiring.open(link) else wiring.close()
        }
    }
    val below = remember(available) { BelowPorts { drawer.fitTo(with(density) { it.toDp() }, available) } }
    Column {
        Box(
            Modifier
                .weight(1f, fill = false)
                .onGloballyPositioned { places.controls = it.boundsInRoot() }
                .verticalScroll(scroll)
                .then(modifier)
                .anchor(anchors, Part.Surface)
                .then(picksLines),
        ) {
            // 文字が読めるように、ラインは一番下に敷く。
            PlayLines(routes, anchors, sources, holder, wiring, isPlaying, frame, animationFrame, Modifier.matchParentSize())
            Column {
                // 引いている間は、狙っているパートを動かさないように、面を出さない。
                val chosen = sources.all.firstOrNull { it.id == wiring.sourceId && wiring.pointer == null }
                val isKnob = chosen in sources.macros
                Box(Modifier.fillMaxWidth(), Alignment.BottomCenter) {
                    MacroKnobs(sources.macros, holder, anchors, wiring, Modifier.onSizeChanged { knobsHeight = with(density) { it.height.toDp() } })
                    if (chosen != null && !isKnob) WiringPanel(wiring, holder, chosen, Modifier.fillMaxWidth().heightIn(min = knobsHeight))
                }
                Spacer(Modifier.height(KnobBusHeight))
                Ports(sources, holder, wiring, drawer, isPlaying, frame, anchors, Modifier.onGloballyPositioned { places.parts = it.boundsInRoot() })
                Box(Modifier.onSizeChanged { below.sources = it.height }) {
                    Column {
                        Spacer(Modifier.height(BusHeight))
                        Box(Modifier.onSizeChanged { pagesHeight = with(density) { it.height.toDp() } }) {
                            SourcePages(shelf, sources, wiring, frame, anchors, onEnable)
                        }
                    }
                    if (chosen != null && isKnob) WiringPanel(wiring, holder, chosen, Modifier.padding(top = BusHeight / 2).fillMaxWidth().heightIn(min = pagesHeight + BusHeight / 2))
                }
            }
        }
        if (footer != null) Box(Modifier.onSizeChanged { below.footer = it.height }) { footer() }
    }
}

/** 受け口より下の高さ。引き出しは、ここからせり上がる。 */
private class BelowPorts(private val onChange: (Int) -> Unit) {
    var sources = 0
        set(value) {
            field = value
            onChange(sources + footer)
        }
    var footer = 0
        set(value) {
            field = value
            onChange(sources + footer)
        }
}

/** 線を押したとみなす、線からの距離。 */
private val LineReach = 16.dp
/** 受け口から外れていても、そこで離したとみなす距離。 */
private val PortReach = 20.dp

private fun Density.portsOf(anchors: Anchors) = Section.entries.mapNotNull { section -> anchors[Part.Port(section)]?.let { section to it } }.toMap()

/** 受け口の方へなぞると、線を引く。横へは、ページをめくる操作に譲る。 */
fun Modifier.drawsWire(id: String, wiring: Wiring, anchors: Anchors) = pointerInput(id, wiring, anchors) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> if (over < 0f) change.consume() } ?: return@awaitEachGesture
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
/** 縮めた文字の幅は計算とぴったり同じにならないので、少し余らせる。 */
private const val PORT_FIT = 0.97f
/** ほかのソースを選んでいる間の、部品の濃さ。 */
const val ASIDE_ALPHA = 0.35f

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
    modifier: Modifier = Modifier,
) {
    val byId = remember(sources) { sources.all.associateBy { it.id } }
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    // まだ使っていないサンプルを足す間も、どこを編集しているかを見せる。
    val sections = Section.entries.filter { it in holder.sections || it == drawer.section }
    val names = sections.map { stringResource(it.label) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val texts = with(LocalDensity.current) { names.map { measurer.measure(it, style, maxLines = 1).size.width.toDp() } }
        // 文字を大きくしている端末や細い画面では、全部の名前が収まるまで、同じ割合で縮める。
        val room = maxWidth - PortGap * (names.size - 1) - PortMargin * 2 * names.size
        val scale = (room / texts.fold(0.dp) { sum, it -> sum + it } * PORT_FIT).coerceAtMost(1f)
        val widths = texts.map { it * scale + PortMargin * 2 }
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
                val isHeld = holder.connections.keys.any { it.sourceId == wiring.heldId && it.destination.section == section }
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
                        // 回しているつまみが、どこに効いているかを見せる。
                        if (isHeld) return@GlowCanvas frame(10.dp, UserColor, 1f, 2.dp, MERGED_HALO)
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
                        softWrap = false,
                        style = if (scale < 1f) style.copy(fontSize = style.fontSize * scale, letterSpacing = 0.sp) else style,
                    )
                }
            }
        }
    }
}

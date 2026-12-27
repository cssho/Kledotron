package io.github.cssho.kledotron.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.sectionLevel
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.record.SoundRecording
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.show.Picture
import io.github.cssho.kledotron.show.Recording
import io.github.cssho.kledotron.show.RecordingMessage
import io.github.cssho.kledotron.show.Review
import io.github.cssho.kledotron.show.ShowPicture
import io.github.cssho.kledotron.show.ShowRenderer
import io.github.cssho.kledotron.show.ShowScreen
import io.github.cssho.kledotron.show.ShowSize
import io.github.cssho.kledotron.show.SoundButton
import io.github.cssho.kledotron.show.rememberShowRenderer
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** メーターの描き直しは 30 回/秒程度に抑え、電力を使いすぎないようにする。 */
private const val METER_FRAME_MILLIS = 33L
/** 縦画面で、全部のソースが一度に見える列の数。 */
private const val METER_COLUMNS = 5
private val NarrowestMeter = 60.dp
private val SmallDial = 38.dp
private val LargeDial = 64.dp
/** 縦画面で、絵の中心を置く高さの割合。 */
private const val PICTURE_CENTER = 0.34f
/** 横長の画面で、右側の操作に使う幅の割合。 */
private const val WIDE_SIGNALS = 0.36f
/** 横長の画面での、画面の高さに対する絵の幅の割合。 */
private const val WIDE_PICTURE = 0.875f
/** ラインが横に渡る場所の高さ。 */
private val BusHeight = 42.dp

/** 枠の明るさの刻み。これより小さい変化は見えないので、描き直さない。 */
private const val PORT_STEPS = 50
/** 何も届いていない受け口の、枠の明るさ。 */
private const val QUIET_PORT = 0.22f

private enum class Page(@param:StringRes val label: Int) {
    PLAY(R.string.tab_play),
    CONNECT(R.string.tab_connect),
    DETAIL(R.string.tab_detail),
}

@Composable
fun MainScreen(
    playback: Playback,
    sources: SourceRegistry,
    patchHolder: PatchHolder,
    settings: Settings,
    midi: MidiOutput,
    sound: SoundRecording,
    studio: SampleStudio,
    samples: SampleStore,
    onShowing: (Boolean) -> Unit,
    onEnable: (Source) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(Page.PLAY) }
    var isShowing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isShowing) { onShowing(isShowing) }
    var picture by rememberSaveable { mutableStateOf(Picture.ORBIT) }
    val renderer = rememberShowRenderer(sources, patchHolder, picture)
    val isPlaying = playback.isPlaying
    val onToggle = playback::toggle
    val recorded = sound.state
    if (recorded is Recording.Saved) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Review(recorded, isPlaying, onToggle, onClose = sound::dismiss)
        }
        return
    }
    if (isShowing) {
        ShowScreen(
            renderer,
            sources,
            patchHolder,
            sound,
            picture,
            onPicture = { picture = it },
            isPlaying,
            onToggle,
            onClose = { isShowing = false },
        )
        return
    }
    val frame = rememberMeterFrame()
    val animationFrame = rememberAnimationFrame(isPlaying)
    BackHandler(enabled = page != Page.PLAY) { page = Page.PLAY }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black),
    ) {
        val isWide = maxWidth > maxHeight
        if (page == Page.PLAY) Backdrop(renderer, sources, isWide)
        Column(Modifier.safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Column {
                Header(
                    isPlaying,
                    onToggle,
                    recordButton = { SoundButton(sound, isPlaying) },
                    patchPicker = { PatchPicker(patchHolder) },
                    // 横長の画面は高さが足りないので、タブも同じ段に置く。
                    tabs = if (isWide) ({ Tabs(page, onSelect = { page = it }) }) else null,
                )
                if (!isWide) Tabs(page, onSelect = { page = it })
            }
            RecordingMessage(recorded, sound::dismiss)
            if (playback.hasError) Text(stringResource(R.string.audio_error), color = MaterialTheme.colorScheme.error)
            when (page) {
                Page.PLAY -> {
                    val signals = @Composable { signalsModifier: Modifier ->
                        Signals(sources, patchHolder, isPlaying, frame, animationFrame, onEnable, signalsModifier)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (isWide) {
                            signals(Modifier.align(Alignment.CenterEnd).fillMaxWidth(WIDE_SIGNALS))
                        } else {
                            signals(Modifier.align(Alignment.BottomCenter))
                        }
                        FrameButton({ isShowing = true }, Modifier.align(Alignment.TopStart), container = Color.Black) {
                            Text(stringResource(R.string.show))
                        }
                    }
                }
                Page.CONNECT -> ConnectScreen(
                    sources,
                    patchHolder,
                    isPlaying,
                    frame,
                    animationFrame,
                    isWide,
                    Modifier.weight(1f),
                )
                Page.DETAIL -> DetailScreen(
                    sources,
                    patchHolder,
                    settings,
                    midi,
                    playback,
                    studio,
                    samples,
                    frame,
                    isWide,
                    onEnable,
                    Modifier.weight(1f),
                )
            }
        }
    }
}

/** 操作の後ろに敷く、ショーの絵。操作と重なる側は、文字が読めるように暗くする。 */
@Composable
private fun BoxWithConstraintsScope.Backdrop(renderer: ShowRenderer, sources: SourceRegistry, isWide: Boolean) {
    val width = if (isWide) minOf(maxWidth * (1f - WIDE_SIGNALS), maxHeight * WIDE_PICTURE) else maxWidth
    val height = width * ShowSize.height / ShowSize.width
    val center = if (isWide) maxHeight / 2 else maxHeight * PICTURE_CENTER
    val left = if (isWide) (maxWidth * (1f - WIDE_SIGNALS) - width) / 2 else 0.dp
    // 絵は画面より縦に長いので、はみ出す大きさのまま置く。
    Box(Modifier.matchParentSize().clipToBounds()) {
        ShowPicture(
            renderer,
            sources,
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(left, center - height / 2).requiredSize(width, height),
        )
    }
    val shade = if (isWide) {
        // 絵の左右の端が、切れて見えないようにする。
        val from = left / maxWidth
        val to = (left + width) / maxWidth
        val soft = (to - from) * 0.14f
        Brush.horizontalGradient(from to Color.Black, from + soft to Color.Transparent, to - soft to Color.Transparent, to to Color.Black)
    } else {
        Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.75f), 0.14f to Color.Transparent, 0.42f to Color.Transparent, 0.58f to Color.Black.copy(alpha = 0.84f), 0.76f to Color.Black)
    }
    Box(Modifier.matchParentSize().background(shade))
}

@Composable
private fun Tabs(selected: Page, onSelect: (Page) -> Unit) {
    SecondaryTabRow(
        selected.ordinal,
        containerColor = Color.Black,
        contentColor = Color.White,
        indicator = {
            TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(selected.ordinal), color = Color.White)
        },
    ) {
        for (page in Page.entries) {
            Tab(
                selected = page == selected,
                onClick = { onSelect(page) },
                text = { Text(stringResource(page.label)) },
                unselectedContentColor = QuietText,
            )
        }
    }
}

@Composable
private fun Header(
    isPlaying: Boolean,
    onToggle: () -> Unit,
    recordButton: @Composable () -> Unit,
    patchPicker: @Composable () -> Unit,
    tabs: (@Composable () -> Unit)?,
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(
            stringResource(R.string.app_name),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            letterSpacing = 1.sp,
            maxLines = 1,
        )
        if (tabs != null) Box(Modifier.weight(1f).padding(horizontal = 16.dp)) { tabs() }
        // 名前が長い時は、残りの幅に収めて省略する。
        Box(if (tabs == null) Modifier.weight(1f) else Modifier.widthIn(max = 200.dp), Alignment.CenterEnd) {
            patchPicker()
        }
        recordButton()
        MainButton(onToggle) {
            Text(stringResource(if (isPlaying) R.string.stop else R.string.play))
        }
    }
}

/** マクロ、ソース、受け口と、その間を流れるライン。 */
@Composable
private fun Signals(
    sources: SourceRegistry,
    holder: PatchHolder,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    onEnable: (Source) -> Unit,
    modifier: Modifier,
) {
    val anchors = remember { Anchors() }
    Box(modifier.anchor(anchors, Part.Surface)) {
        // 文字が読めるように、ラインは一番下に敷く。
        PlayLines(anchors, sources, holder, isPlaying, frame, animationFrame, Modifier.matchParentSize())
        Column {
            MacroKnobs(sources.macros, holder, anchors)
            Meters(sources, holder, frame, anchors, onEnable, Modifier.weight(1f, fill = false))
            Spacer(Modifier.height(BusHeight))
            Ports(sources, holder, isPlaying, frame, anchors)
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

/** 文字を大きくしている時は列を減らし、入りきらない分はスクロールで見せる。 */
@Composable
private fun Meters(
    sources: SourceRegistry,
    holder: PatchHolder,
    frame: LongState,
    anchors: Anchors,
    onEnable: (Source) -> Unit,
    modifier: Modifier,
) {
    // 使っていないものまで並べると、絵が隠れる。タッチは、絵をなぞることで見えている。
    val used = holder.connections.keys.map { it.sourceId }.toSet()
    val listed = sources.shown.filter { it.id in used && it != sources.touchX && it != sources.touchY }
    // 右の余白は、一番右の列のラインを通すため。
    BoxWithConstraints(modifier.anchor(anchors, Part.SourceArea).padding(end = 6.dp)) {
        val widest = NarrowestMeter * LocalDensity.current.fontScale.coerceAtLeast(1f)
        // 広い画面では、離れた所からも見えるように大きくする。
        val diameter = if (maxWidth > 480.dp && maxHeight > 400.dp) LargeDial else SmallDial
        val columns = (maxWidth / widest).toInt().coerceIn(2, METER_COLUMNS)
        // 上の余白は、一番上の段の光がスクロールの境目で切れないようにするため。
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 14.dp), Arrangement.spacedBy(6.dp)) {
            for (row in listed.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (source in row) SourceMeter(source, frame, diameter, anchors, { onEnable(source) }, Modifier.weight(1f))
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** 流れる動きのための時計。止めている間と、端末の設定で動きを切っている間は 0。 */
@Composable
private fun rememberAnimationFrame(isRunning: Boolean): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(isRunning) {
        val motion = coroutineContext[MotionDurationScale]
        snapshotFlow { isRunning && motion?.scaleFactor != 0f }.collectLatest { isMoving ->
            frame.longValue = 0L
            // 画面の更新のたびに描く。120 回/秒の端末で 60 回に間引くと、間隔が不ぞろいになってカクつく。
            while (isMoving) withFrameNanos { frame.longValue = it }
        }
    }
    return frame
}

@Composable
private fun rememberMeterFrame(): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // delay は画面を消しても止まらない。離れている間も描き直しを続けて、電池を使ってしまう。
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // withFrameNanos で待つと、描かない時も画面の更新(120 回/秒など)のたびに処理が動く。
                delay(METER_FRAME_MILLIS)
                frame.longValue++
            }
        }
    }
    return frame
}

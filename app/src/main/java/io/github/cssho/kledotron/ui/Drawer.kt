package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.patch.TimbrePart
import io.github.cssho.kledotron.patch.Track
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.FrameButton
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 閉じている時の、受け口より下の操作が占める範囲。 */
private val ClosedRange = 0.2f..0.5f
/** 引き出しの高さの割合。操作の範囲の高さに対する値。 */
private const val NORMAL = 0.5f
private const val TALL = 0.64f
/** 引き下げて、ここより低い所で離したら閉じる。 */
private const val CLOSE_BELOW = 0.32f
/** これより速く払ったら、離した所ではなく、払った向きで決める。 */
private val Fling = 600.dp

/** 受け口と引き出しの間。 */
private val DrawerGap = 12.dp
private val PortsHeight = 48.dp
private val DrawerShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
/** 画面の端までの余白。引き出しの面は、ここへもはみ出して敷く。 */
private val ScreenMargin = 16.dp

/** 引き出しに出す中身。 */
sealed interface Sheet {
    /** パートの音色、リズム、曲の編集。 */
    data class Part(val section: Section) : Sheet

    data object Record : Sheet

    data object Bgm : Sheet

    data object Settings : Sheet

    /** 新しい曲と、アプリの変更。 */
    data object News : Sheet
}

/** 受け口より下に重ねて開く面。絵と音は、上で動き続ける。 */
class Drawer(private val scope: CoroutineScope) {
    var sheet by mutableStateOf<Sheet?>(null)
        private set
    val isOpen get() = sheet != null
    /** 編集しているパート。 */
    val section get() = (sheet as? Sheet.Part)?.section

    var showsRhythm by mutableStateOf(false)
    var showsEffects by mutableStateOf(false)

    /** 閉じている時の高さ。ここから開き、ここへ閉じて、受け口をなめらかに動かす。 */
    private var closed = ClosedRange.endInclusive

    /** 開いている時の高さ。続けてほかのパートを押せるように、中身では変えず、使う人が引いた時だけ変える。 */
    private var opened = NORMAL

    /** @param below 受け口より下にある操作の高さ。 */
    fun fitTo(below: Dp, available: Dp) {
        closed = ((below - DrawerGap) / available).coerceIn(ClosedRange)
    }

    /** 全体のうち、引き出しが占める高さ。 */
    val height = Animatable(closed)

    /** 開いているパートをもう一度選ぶと、閉じる。 */
    fun toggle(next: Section) = toggle(Sheet.Part(next))

    fun toggle(next: Sheet) = if (sheet == next) close() else open(next)

    fun open(next: Sheet) {
        val isOpening = sheet == null
        sheet = next
        scope.launch {
            if (isOpening) height.snapTo(closed)
            height.animateTo(opened, tween(MOVE_MILLIS))
        }
    }

    /** 受け口を元の高さに戻してから、元の操作に替える。 */
    fun close() {
        scope.launch {
            height.animateTo(closed, tween(QUICK_MILLIS))
            sheet = null
        }
    }

    fun dragBy(share: Float) {
        scope.launch { height.snapTo((height.value - share).coerceIn(0.1f, TALL)) }
    }

    /** @param speed 下向きが正。1 秒あたりの、全体に対する割合。 */
    fun release(speed: Float, fling: Float) {
        val at = height.value
        when {
            speed > fling -> if (at > NORMAL) settle(NORMAL) else close()
            speed < -fling -> settle(TALL)
            at < CLOSE_BELOW -> close()
            else -> settle(if (at < (NORMAL + TALL) / 2) NORMAL else TALL)
        }
    }

    private fun settle(to: Float) {
        opened = to
        scope.launch { height.animateTo(to, tween(MOVE_MILLIS)) }
    }
}

@Composable
fun rememberDrawer(): Drawer {
    val scope = rememberCoroutineScope()
    return remember { Drawer(scope) }
}

private val Section.timbre
    get() = when (this) {
        Section.PAD -> TimbrePart.PAD
        Section.ARPEGGIO -> TimbrePart.ARPEGGIO
        Section.DRUMS -> TimbrePart.DRUMS
        Section.BASS -> TimbrePart.BASS
        Section.SAMPLES -> TimbrePart.SAMPLE_1
        Section.GLOBAL -> TimbrePart.EFFECTS
    }

private val Section.tracks
    get() = when (this) {
        Section.ARPEGGIO -> listOf(Track.ARPEGGIO)
        Section.BASS -> listOf(Track.BASS)
        Section.DRUMS -> Track.entries.filter { !it.isPitched && it.sampleSlot == null }
        else -> emptyList()
    }

/** 編集に使うもの。 */
class EditorTools(
    val sources: SourceRegistry,
    val settings: Settings,
    val studio: SampleStudio,
    val samples: SampleStore,
    val songStep: State<Int?>,
)

/**
 * @param available 受け口と引き出しに使える高さ。
 * @param isWide 横長の画面。絵は左にあるので、高さいっぱいに開いたままにする。
 * @param footer 開いている間も、一番下の同じ位置に残すもの。ほかの場所に出ている時は null。
 * @param action 始めるボタン。中身を送っても、いつも見えるようにする。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrawerSheet(
    drawer: Drawer,
    available: Dp,
    isWide: Boolean,
    footer: (@Composable () -> Unit)?,
    header: @Composable RowScope.() -> Unit,
    action: (@Composable () -> Unit)? = null,
    content: @Composable (columns: Int) -> Unit,
) {
    val density = LocalDensity.current
    val height = if (isWide) available - PortsHeight - DrawerGap else available * drawer.height.value
    val inset = with(density) { WindowInsets.systemBarsIgnoringVisibility.getBottom(this).toDp() }
    val dragging = rememberDraggableState { drawer.dragBy(with(density) { it.toDp() } / available) }
    val drags = Modifier.draggable(
        dragging,
        Orientation.Vertical,
        enabled = !isWide,
        onDragStopped = { drawer.release(with(density) { it.toDp() } / available, Fling / available) },
    )
    // すき間からも引けるようにする。上のつまみを狙った指が、少し外れやすい。
    Spacer(drags.fillMaxWidth().height(DrawerGap))
    Column(
        Modifier
            .height(height.coerceAtLeast(1.dp))
            .reachesEdges(ScreenMargin, ScreenMargin + inset)
            .clip(DrawerShape)
            .background(Panel)
            // 面の上のタッチを、後ろの絵に通さない。
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(bottom = inset + ScreenMargin),
    ) {
        Column(drags.fillMaxWidth()) {
            if (isWide) {
                Spacer(Modifier.height(8.dp))
            } else {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 8.dp, bottom = 4.dp)
                        .size(36.dp, 4.dp)
                        .background(MarkLine, CircleShape),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = ScreenMargin, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                header()
                SymbolAction(Symbols.Close, R.string.show_close, drawer::close)
            }
        }
        key(drawer.sheet, drawer.showsRhythm, drawer.showsEffects) {
            BoxWithConstraints(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // 文字が大きい時は、名前と値が重ならないように 1 列にする。
                val columns = if ((maxWidth - ScreenMargin * 2) / density.fontScale < 320.dp) 1 else 2
                Column(
                    Modifier.padding(start = ScreenMargin, top = 8.dp, end = ScreenMargin, bottom = ScreenMargin),
                    Arrangement.spacedBy(16.dp),
                ) {
                    content(columns)
                }
            }
        }
        if (action != null || footer != null) Box(Modifier.fillMaxWidth().height(1.dp).background(QuietLine))
        if (action != null) Box(Modifier.padding(start = ScreenMargin, top = 8.dp, end = ScreenMargin)) { action() }
        if (footer != null) Box(Modifier.padding(horizontal = ScreenMargin)) { footer() }
    }
}

/** 余白をはみ出して、画面の端まで広げる。置き場所の大きさは変えない。 */
private fun Modifier.reachesEdges(side: Dp, below: Dp) = layout { measurable, constraints ->
    val x = side.roundToPx()
    val y = below.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth + x * 2, constraints.maxHeight + y))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-x, 0) }
}

/** パートの音色、リズム、曲を編集する引き出し。 */
@Composable
fun PartSheet(drawer: Drawer, section: Section, holder: PatchHolder, tools: EditorTools, available: Dp, isWide: Boolean, footer: (@Composable () -> Unit)?) {
    var part by rememberSaveable(section) { mutableStateOf(section.timbre) }
    // 消したままのパートに気づかず、音が出ないと迷わせない。
    DisposableEffect(holder, section) { onDispose { holder.soloOnly(null) } }
    DrawerSheet(drawer, available, isWide, footer, header = { PartHeader(drawer, section, part, holder) }) { columns ->
        when {
            section == Section.GLOBAL && !drawer.showsEffects -> SongEditor(drawer, holder, tools)
            section.tracks.isNotEmpty() && drawer.showsRhythm -> RhythmEditor(section.tracks, holder, tools.songStep)
            else -> TimbreEditor(part, { part = it }, holder, tools, columns)
        }
    }
}

@Composable
fun RowScope.DrawerTitle(@StringRes title: Int) =
    Text(stringResource(title), Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleMedium)

@Composable
private fun RowScope.PartHeader(drawer: Drawer, section: Section, part: TimbrePart, holder: PatchHolder) {
    when {
        section == Section.GLOBAL -> Box(Modifier.weight(1f)) {
            Choice(R.string.detail_song, R.string.timbre_effects, drawer.showsEffects) { drawer.showsEffects = it }
        }
        section.tracks.isNotEmpty() -> Box(Modifier.weight(1f)) {
            Choice(R.string.detail_timbre, R.string.theory_rhythm, drawer.showsRhythm) { drawer.showsRhythm = it }
        }
        else -> DrawerTitle(R.string.detail_timbre)
    }
    val isEmptySlot = part.slot?.let { holder.samples[it] == null } ?: false
    if (part.canSolo && !isEmptySlot) {
        val isSolo = holder.solo == part
        val state = stringResource(if (isSolo) R.string.timbre_solo_on else R.string.timbre_solo_off)
        FrameButton(
            { holder.soloOnly(if (isSolo) null else part) },
            Modifier.semantics { stateDescription = state },
            container = if (isSolo) SelectedFill else Color.Transparent,
        ) {
            Text(stringResource(R.string.timbre_solo), color = if (isSolo) UserColor else Color.White, maxLines = 1)
        }
    }
}

@Composable
private fun Choice(@StringRes first: Int, @StringRes second: Int, isSecond: Boolean, onSelect: (Boolean) -> Unit) =
    Segments(listOf(false, true), isSecond, { stringResource(if (it) second else first) }, Modifier.widthIn(max = 200.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)), onSelect)

/** キー、テンポ、コード進行。 */
@Composable
private fun SongEditor(drawer: Drawer, holder: PatchHolder, tools: EditorTools) {
    KeyEditor(holder)
    ProgressionEditor(holder, tools.settings, tools.songStep)
    // サンプルを使っていない曲では、受け口が並ばない。
    if (Section.SAMPLES !in holder.sections) {
        FrameButton({ drawer.open(Sheet.Part(Section.SAMPLES)) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.sample_add)) }
    }
}

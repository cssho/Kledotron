package io.github.cssho.kledotron.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.SourceRegistry
import kotlinx.coroutines.delay

/** メーターの描き直しは 30 回/秒程度に抑え、電力を使いすぎないようにする。 */
private const val METER_FRAME_MILLIS = 33L
/** 流れる動きは、最大 60 回/秒。画面の更新とのずれを見込んで、少し短くする。 */
private const val ANIMATION_FRAME_NANOS = 1_000_000_000L / 60 - 4_000_000L
/** 縦画面で、全部のソースが一度に見える列の数。 */
private const val METER_COLUMNS = 5
private val NarrowestMeter = 60.dp
private val SmallDial = 38.dp
private val LargeDial = 64.dp

private enum class Page(@param:StringRes val label: Int) {
    PLAY(R.string.tab_play),
    CONNECT(R.string.tab_connect),
}

@Composable
fun MainScreen(
    isPlaying: Boolean,
    hasError: Boolean,
    sources: SourceRegistry,
    patchHolder: PatchHolder,
    onToggle: () -> Unit,
    onEnableWifiScan: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(Page.PLAY) }
    val frame = rememberMeterFrame()
    val animationFrame = rememberAnimationFrame(isPlaying)
    BackHandler(enabled = page != Page.PLAY) { page = Page.PLAY }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(16.dp),
    ) {
        val isWide = maxWidth > maxHeight
        val padHeight = maxHeight * 0.25f
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Header(
                isPlaying,
                onToggle,
                patchPicker = { PatchPicker(patchHolder) },
                // 横長の画面は高さが足りないので、タブも同じ段に置く。
                tabs = if (isWide) ({ Tabs(page, onSelect = { page = it }) }) else null,
            )
            if (hasError) Text(stringResource(R.string.audio_error), color = MaterialTheme.colorScheme.error)
            if (!isWide) Tabs(page, onSelect = { page = it })
            when (page) {
                Page.PLAY -> if (isWide) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(3f), Arrangement.spacedBy(8.dp)) {
                            MacroKnobs(sources.macros, patchHolder)
                            Meters(sources, frame, onEnableWifiScan, Modifier.weight(1f))
                        }
                        XyPad(sources.touchX, sources.touchY, animationFrame, Modifier.weight(2f).fillMaxHeight())
                    }
                } else {
                    MacroKnobs(sources.macros, patchHolder)
                    Meters(sources, frame, onEnableWifiScan, Modifier.weight(1f))
                    XyPad(sources.touchX, sources.touchY, animationFrame, Modifier.fillMaxWidth().height(padHeight))
                }
                Page.CONNECT -> ConnectScreen(sources, patchHolder, frame, isWide, Modifier.weight(1f))
            }
        }
    }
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
            Tab(selected = page == selected, onClick = { onSelect(page) }, text = { Text(stringResource(page.label)) })
        }
    }
}

@Composable
private fun Header(
    isPlaying: Boolean,
    onToggle: () -> Unit,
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
        OutlinedButton(onClick = onToggle, contentPadding = PaddingValues(horizontal = 14.dp)) {
            Text(stringResource(if (isPlaying) R.string.stop else R.string.play))
        }
    }
}

/** 文字を大きくしている時は列を減らし、入りきらない分はスクロールで見せる。 */
@Composable
private fun Meters(sources: SourceRegistry, frame: LongState, onEnableWifiScan: () -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val widest = NarrowestMeter * LocalDensity.current.fontScale.coerceAtLeast(1f)
        // 広い画面では、離れた所からも見えるように大きくする。
        val diameter = if (maxWidth > 480.dp && maxHeight > 400.dp) LargeDial else SmallDial
        val columns = (maxWidth / widest).toInt().coerceIn(2, METER_COLUMNS)
        // 上の余白は、一番上の段の光がスクロールの境目で切れないようにするため。
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp), Arrangement.spacedBy(6.dp)) {
            for (row in sources.metered.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (source in row) SourceMeter(source, frame, diameter, onEnableWifiScan, Modifier.weight(1f))
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** 流れる動きのための時計。止めている間と、端末の設定で動きを切っている間は進まない。 */
@Composable
private fun rememberAnimationFrame(isRunning: Boolean): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(isRunning) {
        if (!isRunning || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var shownAt = 0L
        while (true) {
            withFrameNanos { now ->
                if (now - shownAt >= ANIMATION_FRAME_NANOS) {
                    shownAt = now
                    frame.longValue = now
                }
            }
        }
    }
    return frame
}

@Composable
private fun rememberMeterFrame(): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            // withFrameNanos で待つと、描かない時も画面の更新(120 回/秒など)のたびに処理が動く。
            delay(METER_FRAME_MILLIS)
            frame.longValue++
        }
    }
    return frame
}

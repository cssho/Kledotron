package io.github.cssho.kledotron.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.SourceRegistry
import kotlinx.coroutines.delay

/** メーターの描き直しは 30 回/秒程度に抑え、性能の低い端末で音に影響しないようにする。 */
private const val METER_FRAME_MILLIS = 33L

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
    BackHandler(enabled = page != Page.PLAY) { page = Page.PLAY }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(16.dp),
    ) {
        val isWide = maxWidth > maxHeight
        val padHeight = maxHeight * 0.3f
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Header(isPlaying, hasError, onToggle)
            Tabs(page, onSelect = { page = it })
            when (page) {
                Page.PLAY -> {
                    PatchPicker(patchHolder)
                    MacroKnobs(sources.macros, patchHolder)
                    if (isWide) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Meters(sources, frame, onEnableWifiScan, Modifier.weight(3f))
                            XyPad(sources.touchX, sources.touchY, Modifier.weight(2f).fillMaxHeight())
                        }
                    } else {
                        Meters(sources, frame, onEnableWifiScan, Modifier.weight(1f))
                        XyPad(sources.touchX, sources.touchY, Modifier.fillMaxWidth().height(padHeight))
                    }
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
private fun Header(isPlaying: Boolean, hasError: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.app_name),
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall,
        )
        OutlinedButton(onClick = onToggle) {
            Text(stringResource(if (isPlaying) R.string.stop else R.string.play))
        }
    }
    if (hasError) {
        Text(stringResource(R.string.audio_error), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Meters(sources: SourceRegistry, frame: LongState, onEnableWifiScan: () -> Unit, modifier: Modifier) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(sources.metered) { source -> SourceMeter(source, frame, onEnableWifiScan) }
    }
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

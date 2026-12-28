package io.github.cssho.kledotron.ui

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.shownName
import io.github.cssho.kledotron.play.Bgm
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.show.HideSystemBars
import io.github.cssho.kledotron.show.Picture
import io.github.cssho.kledotron.show.ShowRenderer
import io.github.cssho.kledotron.show.captionImage
import io.github.cssho.kledotron.source.SourceRegistry
import kotlinx.coroutines.delay

/** 触った後、操作を見せておく時間。 */
private const val SHOWN_MILLIS = 5_000L
private const val VEIL_MILLIS = 400

/** BGM を流している間の画面。ふだんは絵だけで、触ると操作が出る。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BgmScreen(bgm: Bgm, playback: Playback, renderer: ShowRenderer, sources: SourceRegistry, holder: PatchHolder, usualPicture: Picture, hasCaption: Boolean) {
    var touches by remember { mutableIntStateOf(0) }
    var isAwake by remember { mutableStateOf(true) }
    val isPlaying = playback.isPlaying
    val context = LocalContext.current
    LaunchedEffect(touches, isPlaying) {
        isAwake = true
        // 止まっている間と、読み上げを使っている間は、操作を探せるように出したままにする。
        val isExploring = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (!isPlaying || isExploring) return@LaunchedEffect
        delay(SHOWN_MILLIS)
        isAwake = false
    }
    val appName = stringResource(R.string.app_name)
    val name = holder.shownName
    // 操作と一緒に曲名を出すので、その間は重ねない。
    LaunchedEffect(isAwake, name, hasCaption) {
        renderer.setCaption(if (!isAwake && hasCaption) captionImage(appName, name) else null)
    }
    val veil = remember { Animatable(0f) }
    var isFirst by remember { mutableStateOf(true) }
    LaunchedEffect(bgm.picture) {
        // 絵が急に跳ばないように、暗くしてから入れ替える。
        if (!isFirst) veil.animateTo(1f, tween(VEIL_MILLIS))
        isFirst = false
        renderer.picture = bgm.picture
        veil.animateTo(0f, tween(VEIL_MILLIS * 2))
    }
    DisposableEffect(renderer) { onDispose { renderer.picture = usualPicture } }
    BackHandler(onBack = playback::endBgm)
    HideSystemBars()
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
                touches++
            }
        },
    ) {
        Backdrop(renderer, sources, maxWidth > maxHeight, isResting = true, headerBottom = 0.dp, controlsTop = maxHeight, showsPosition = false)
        Box(Modifier.matchParentSize().drawBehind { if (veil.value > 0f) drawRect(Color.Black, alpha = veil.value) })
        val margins = Modifier
            .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))
            .padding(16.dp)
        Box(margins.align(Alignment.TopStart)) {
            Resting(isAwake) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        name,
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Remaining(bgm)
                    if (playback.hasError) Text(stringResource(R.string.audio_error), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Box(margins.align(Alignment.BottomCenter).fillMaxWidth()) {
            Resting(isAwake) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    FrameButton(playback::endBgm, container = Panel) { Text(stringResource(R.string.bgm_end), maxLines = 1) }
                    Spacer(Modifier.weight(1f))
                    FrameButton(playback::skipBgm, container = Panel) { Symbol(Symbols.Next, R.string.bgm_next) }
                    MainButton(playback::toggle) {
                        if (isPlaying) Symbol(Symbols.Stop, R.string.stop) else Symbol(Symbols.Play, R.string.play)
                    }
                }
            }
        }
    }
}

@Composable
private fun Remaining(bgm: Bgm) {
    // 残りは細かく変わるので、秒が変わった時だけ書き直す。
    val seconds by remember(bgm) { derivedStateOf { (bgm.remainingMillis + 999) / 1000 } }
    val text = when {
        bgm.isChanging -> stringResource(R.string.bgm_changing)
        bgm.staysOnSong -> return
        else -> stringResource(R.string.bgm_remaining, "%d:%02d".format(seconds / 60, seconds % 60))
    }
    Text(text, color = QuietText, style = MaterialTheme.typography.bodyMedium)
}

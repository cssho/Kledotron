package io.github.cssho.kledotron.show

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.TimbreItem
import io.github.cssho.kledotron.patch.shownName
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.FrameButton
import io.github.cssho.kledotron.ui.QUICK_MILLIS
import io.github.cssho.kledotron.ui.SLOW_MILLIS
import io.github.cssho.kledotron.ui.Symbol
import io.github.cssho.kledotron.ui.Symbols
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay

private const val AWAKE_MILLIS = 3_000L
private const val ASLEEP_ALPHA = 0.3f
/** 1 分あたりの拍を、1 秒あたりの 16 分音符に直す。 */
private const val STEPS_PER_MINUTE_BEAT = 4f / 60f

/**
 * 見せるための全画面の絵。なぞると、プレイ画面と同じように音が変わる。
 *
 * @param loop 開いてすぐに録画する長さ。録り終えるか、やめたら閉じる。null なら、絵を見せるだけ。
 */
@Composable
fun ShowScreen(
    renderer: ShowRenderer,
    sources: SourceRegistry,
    holder: PatchHolder,
    hasCaption: Boolean,
    loop: Loop?,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    onClose: () -> Unit,
) {
    val recording = renderer.recordings.state
    // 絵の面が作り直されても、もう一度録り始めない。
    var requested by remember { mutableStateOf(loop) }
    val cancel = {
        renderer.stopRecording()
        onClose()
    }
    /** 触るたびに増える。ボタンを明るくするきっかけにする。 */
    var touches by remember { mutableIntStateOf(0) }
    BackHandler {
        when {
            recording == Recording.Waiting -> cancel()
            recording == Recording.Running -> renderer.stopRecording()
            else -> onClose()
        }
    }
    HideSystemBars()

    val appName = stringResource(R.string.app_name)
    val name = holder.shownName
    LaunchedEffect(name, hasCaption) { renderer.setCaption(if (hasCaption) captionImage(appName, name) else null) }
    DisposableEffect(renderer) {
        renderer.reach = 0f..1f
        // プレイ画面の後ろの絵には、名前を重ねない。
        onDispose { renderer.setCaption(null) }
    }

    if (recording is Recording.Saved) {
        Review(recording, isPlaying, onToggle, onClose = {
            renderer.recordings.dismiss()
            onClose()
        })
        return
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
                touches++
            }
        },
        Alignment.Center,
    ) {
        ShowPicture(renderer, sources, Modifier.aspectRatio(ShowSize.width.toFloat() / ShowSize.height)) {
            requested?.let(renderer::record)
            requested = null
        }
        val controls = @Composable {
            when {
                recording == Recording.Waiting -> {
                    WaitButton(renderer)
                    ShowButton(R.string.record_cancel, onClick = cancel)
                }
                recording == Recording.Running -> StopButton(renderer)
                recording == Recording.Saving -> ShowButton(R.string.record_saving) {}
                else -> FrameButton(onClose, container = ButtonFill) { Symbol(Symbols.Close, R.string.show_close) }
            }
        }
        RecordingMessage(recording, renderer.recordings::dismiss, Modifier.align(Alignment.Center))
        val brightness = rememberBrightness(touches)
        val faded = Modifier.graphicsLayer { alpha = brightness() }
        // 絵は縦長なので、横長の画面では右、縦長の画面では下が余る。
        if (maxWidth > maxHeight) {
            Column(
                faded.align(Alignment.CenterEnd).padding(24.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterHorizontally,
            ) { controls() }
        } else {
            // 1 行に入り切らない時は、折り返す。
            FlowRow(
                faded.align(Alignment.BottomCenter).padding(horizontal = 8.dp).padding(bottom = 10.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) { controls() }
        }
    }
}

/** 録れる長さ。曲の周回に合わせる。 */
@Composable
fun rememberLoops(holder: PatchHolder): List<Loop> {
    val theory = holder.theory
    // つまみなどでテンポが変わっていることもあるので、今の速さで計算する。
    val pace = remember(theory.tempo) { NativeEngine.stepsPerSecond() }.takeIf { it > 0f } ?: (theory.tempo * STEPS_PER_MINUTE_BEAT)
    return loopsFor(theory.loopSteps, pace)
}

/** 曲の頭に戻るまで待つことがあるので、残り時間を見せる。 */
@Composable
private fun WaitButton(renderer: ShowRenderer) {
    val seconds by produceSeconds(renderer.recordings::secondsToStart)
    ShowButton(if (seconds > 3) stringResource(R.string.record_waiting_seconds, seconds) else stringResource(R.string.record_waiting)) {}
}

/** 残り時間を見せる。押すと、そこまでを保存する。 */
@Composable
private fun StopButton(renderer: ShowRenderer) {
    val seconds by produceSeconds(renderer.recordings::seconds)
    ShowButton(stringResource(R.string.record_stop, seconds / 60, seconds % 60), onClick = renderer::stopRecording)
}

/** 触ってからしばらくは明るく、その後は絵のじゃまにならない明るさになる。 */
@Composable
private fun rememberBrightness(touches: Int): () -> Float {
    var isAwake by remember { mutableStateOf(true) }
    LaunchedEffect(touches) {
        isAwake = true
        delay(AWAKE_MILLIS)
        isAwake = false
    }
    val alpha = animateFloatAsState(if (isAwake) 1f else ASLEEP_ALPHA, tween(if (isAwake) QUICK_MILLIS else SLOW_MILLIS), label = "controls")
    return { alpha.value }
}

@Composable
private fun ShowButton(label: Int, modifier: Modifier = Modifier, onClick: () -> Unit) =
    ShowButton(stringResource(label), modifier, onClick)

@Composable
private fun ShowButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = FrameButton(
    onClick,
    modifier,
    container = ButtonFill,
) { Text(label, maxLines = 1) }

/** 明るい絵の上でも、ボタンの中が読める濃さ。 */
private val ButtonFill = Color.Black.copy(alpha = 0.6f)

/** 絵を描く役を用意し、今のパッチに合わせる。ショーとプレイ画面で、同じ絵を続けて使う。 */
@Composable
fun rememberShowRenderer(sources: SourceRegistry, holder: PatchHolder, picture: Picture): ShowRenderer {
    val context = LocalContext.current
    val renderer = remember { ShowRenderer(context.applicationContext, sources) }
    DisposableEffect(renderer) { onDispose(renderer::release) }
    LaunchedEffect(picture) { renderer.picture = picture }
    val color = holder.patch.color
    val root = holder.theory.root
    LaunchedEffect(color, root) { renderer.colors = showColors(color, root) }
    val timbre = holder.timbre
    LaunchedEffect(timbre) {
        renderer.delaySteps = timbre[TimbreItem.DELAY_STEPS]
        renderer.delayFeedback = timbre[TimbreItem.DELAY_FEEDBACK]
        renderer.delaySend = timbre[TimbreItem.ARP_DELAY]
        renderer.texture = textureOf(timbre)
    }
    val connections = holder.patch.connections
    LaunchedEffect(connections) { renderer.connections = connections }
    LaunchedEffect(renderer) {
        val motion = coroutineContext[MotionDurationScale]
        snapshotFlow { motion?.scaleFactor != 0f }.collect { renderer.isMoving = it }
    }
    return renderer
}

/**
 * 音に合わせて動く絵。なぞると音が変わる。縦横の比は、呼ぶ側で 9:16 にする。
 *
 * @param onReady 絵を出す面ができた時。録画は、面がなくなると終わるので、これより後に始める。
 */
@Composable
fun ShowPicture(renderer: ShowRenderer, sources: SourceRegistry, modifier: Modifier, onReady: () -> Unit = {}) {
    val description = stringResource(R.string.show_picture)
    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        renderer.attach(holder.surface)
                        onReady()
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                    override fun surfaceDestroyed(holder: SurfaceHolder) = renderer.detach()
                })
            }
        },
        modifier
            .semantics { contentDescription = description }
            .pointerInput(sources) {
                fun moveTo(position: Offset) {
                    sources.touchX.moveTo(position.x / size.width)
                    val reach = renderer.reach
                    sources.touchY.moveTo((reach.endInclusive - position.y / size.height) / (reach.endInclusive - reach.start))
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    moveTo(down.position)
                    renderer.isTouched = true
                    try {
                        drag(down.id) {
                            moveTo(it.position)
                            it.consume()
                        }
                    } finally {
                        renderer.isTouched = false
                        sources.releaseTouch()
                    }
                }
            },
    )
}

/** 絵だけを見せる間、時計やナビゲーションを隠す。端からなぞると一時的に出る。 */
@Composable
fun HideSystemBars() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val behavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = behavior
        }
    }
    // 共有の画面やダイアログから戻ると、また出ていることがある。
    val isFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(window, isFocused) {
        if (isFocused) WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
    }
}

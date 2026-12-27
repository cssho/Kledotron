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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.TimbreItem
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val AWAKE_MILLIS = 3_000L
private const val SECONDS_CHECK_MILLIS = 200L
private const val ASLEEP_ALPHA = 0.3f
/** 1 分あたりの拍を、1 秒あたりの 16 分音符に直す。 */
private const val STEPS_PER_MINUTE_BEAT = 4f / 60f

/** 見せるための全画面の絵。なぞると、XY パッドと同じように音が変わる。 */
@Composable
fun ShowScreen(
    sources: SourceRegistry,
    holder: PatchHolder,
    settings: Settings,
    picture: Picture,
    onPicture: (Picture) -> Unit,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val renderer = remember { ShowRenderer(context.applicationContext, sources) }
    val recording = renderer.recordings.state
    var choosesTake by remember { mutableStateOf(false) }
    var hasCaption by rememberSaveable { mutableStateOf(true) }
    /** 触るたびに増える。ボタンを明るくするきっかけにする。 */
    var touches by remember { mutableIntStateOf(0) }
    DisposableEffect(renderer) { onDispose(renderer::release) }
    BackHandler {
        when {
            recording == Recording.Waiting || recording is Recording.Running -> renderer.stopRecording()
            choosesTake -> choosesTake = false
            else -> onClose()
        }
    }
    HideSystemBars()

    val appName = stringResource(R.string.app_name)
    val name = holder.patch.name
    LaunchedEffect(name, hasCaption) { renderer.setCaption(if (hasCaption) captionImage(appName, name) else null) }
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

    if (recording is Recording.Saved) {
        // 録ったものの音と重ならないように、見ている間は演奏を止める。
        DisposableEffect(recording) {
            if (isPlaying) onToggle()
            onDispose { if (isPlaying) onToggle() }
        }
        ReviewScreen(recording, onClose = renderer.recordings::dismiss)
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
        Picture(renderer, sources)
        val controls = @Composable {
            when {
                recording == Recording.Waiting -> {
                    WaitButton(renderer)
                    ShowButton(R.string.record_cancel, onClick = renderer::stopRecording)
                }
                recording is Recording.Running -> StopButton(renderer)
                recording == Recording.Saving -> ShowButton(R.string.record_saving) {}
                choosesTake -> {
                    val choose = { take: Take, loop: Loop? ->
                        choosesTake = false
                        renderer.record(take, loop)
                    }
                    if (settings.loopsVideo) LoopChoices(holder, choose) else TakeChoices { choose(it, null) }
                    ShowButton(if (settings.loopsVideo) R.string.take_loop_on else R.string.take_loop_off) {
                        settings.loopVideo(!settings.loopsVideo)
                    }
                    ShowButton(R.string.record_cancel) { choosesTake = false }
                }
                else -> {
                    ShowButton(R.string.show_close, onClick = onClose)
                    val change = stringResource(R.string.show_change, stringResource(picture.label))
                    ShowButton(picture.label, Modifier.semantics { contentDescription = change }) { onPicture(picture.next) }
                    ShowButton(if (hasCaption) R.string.show_caption_hide else R.string.show_caption_show) {
                        hasCaption = !hasCaption
                    }
                    ShowButton(R.string.show_record) { choosesTake = true }
                }
            }
        }
        Message(recording, renderer.recordings::dismiss, Modifier.align(Alignment.Center))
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

/** 録る長さを選ぶ。 */
@Composable
private fun TakeChoices(onChoose: (Take) -> Unit) {
    for (take in Take.entries) ShowButton(take.label) { onChoose(take) }
}

/** ループでは、曲を何周録るかを選ぶ。動画と音声のどちらも、同じように選べる。 */
@Composable
private fun LoopChoices(holder: PatchHolder, onChoose: (Take, Loop) -> Unit) {
    var hasPicture by rememberSaveable { mutableStateOf(true) }
    val theory = holder.theory
    // つまみなどでテンポが変わっていることもあるので、今の速さで計算する。
    val pace = remember { NativeEngine.stepsPerSecond() }.takeIf { it > 0f } ?: (theory.tempo * STEPS_PER_MINUTE_BEAT)
    val period = theory.loopSteps
    for (rounds in roundsFor(period, pace, hasPicture)) {
        key(rounds) {
            val label = stringResource(R.string.take_rounds, rounds, (rounds * period / pace).roundToInt())
            ShowButton(label) { onChoose(if (hasPicture) Take.LONG else Take.SOUND, Loop(period, rounds)) }
        }
    }
    ShowButton(if (hasPicture) R.string.take_loop_video else R.string.take_loop_sound) { hasPicture = !hasPicture }
}

/** ループにする時は、曲の頭に戻るまで待つことがあるので、残り時間を見せる。 */
@Composable
private fun WaitButton(renderer: ShowRenderer) {
    val seconds by produceSeconds(renderer.recordings::secondsToStart)
    ShowButton(if (seconds > 3) stringResource(R.string.record_waiting_seconds, seconds) else stringResource(R.string.record_waiting)) {}
}

@Composable
private fun produceSeconds(read: (Long) -> Int) = produceState(read(System.nanoTime())) {
    while (true) {
        value = read(System.nanoTime())
        delay(SECONDS_CHECK_MILLIS)
    }
}

/** 動画の残り時間か、録音した長さを見せる。押すと、そこまでを保存する。 */
@Composable
private fun StopButton(renderer: ShowRenderer) {
    val seconds by produceSeconds(renderer.recordings::seconds)
    ShowButton(stringResource(R.string.record_stop, seconds / 60, seconds % 60), onClick = renderer::stopRecording)
}

/** 録れなかったことを、しばらく出す。 */
@Composable
private fun Message(recording: Recording, onEnd: () -> Unit, modifier: Modifier) {
    val text = when (recording) {
        Recording.TooShort -> R.string.record_too_short
        Recording.Failed -> R.string.record_failed
        else -> return
    }
    LaunchedEffect(recording) {
        delay(AWAKE_MILLIS)
        onEnd()
    }
    Text(stringResource(text), modifier.background(Color.Black.copy(alpha = 0.7f)).padding(16.dp), color = Color.White)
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
    val alpha = animateFloatAsState(if (isAwake) 1f else ASLEEP_ALPHA, tween(if (isAwake) 100 else 800), label = "controls")
    return { alpha.value }
}

@Composable
private fun ShowButton(label: Int, modifier: Modifier = Modifier, onClick: () -> Unit) =
    ShowButton(stringResource(label), modifier, onClick)

@Composable
private fun ShowButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedButton(
    onClick,
    modifier,
    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Black.copy(alpha = 0.6f)),
    contentPadding = PaddingValues(horizontal = 16.dp),
) { Text(label, maxLines = 1) }

@Composable
private fun Picture(renderer: ShowRenderer, sources: SourceRegistry) {
    val description = stringResource(R.string.show_picture)
    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = renderer.attach(holder.surface)

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                    override fun surfaceDestroyed(holder: SurfaceHolder) = renderer.detach()
                })
            }
        },
        Modifier
            .aspectRatio(ShowSize.width.toFloat() / ShowSize.height)
            .semantics { contentDescription = description }
            .pointerInput(sources) {
                fun moveTo(position: Offset) {
                    sources.touchX.moveTo(position.x / size.width)
                    sources.touchY.moveTo(1f - position.y / size.height)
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
                    }
                }
            },
    )
}

/** ショーの間だけ、時計やナビゲーションを隠す。端からなぞると一時的に出る。 */
@Composable
private fun HideSystemBars() {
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

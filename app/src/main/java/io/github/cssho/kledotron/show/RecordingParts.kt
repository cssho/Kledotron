package io.github.cssho.kledotron.show

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.record.SoundRecording
import io.github.cssho.kledotron.ui.FrameButton
import io.github.cssho.kledotron.ui.Symbol
import io.github.cssho.kledotron.ui.Symbols
import kotlinx.coroutines.delay

private const val SECONDS_CHECK_MILLIS = 200L
private const val MESSAGE_MILLIS = 3_000L

/** 録音を始める。録っている間は長さを見せ、押すと、そこまでを保存する。 */
@Composable
fun SoundButton(sound: SoundRecording, isPlaying: Boolean) {
    if (sound.state == Recording.Running) {
        val seconds by produceSeconds(sound::seconds)
        val stop = stringResource(R.string.sound_stop)
        FrameButton(sound::finish, Modifier.semantics { contentDescription = stop }) {
            Symbol(Symbols.StopRecording, label = null, Modifier.padding(end = 8.dp))
            Text(stringResource(R.string.sound_length, seconds / 60, seconds % 60), maxLines = 1)
        }
    } else {
        val record = stringResource(R.string.sound_record)
        FrameButton(
            sound::start,
            Modifier.semantics { contentDescription = record },
            enabled = isPlaying && sound.state != Recording.Saving,
        ) {
            Symbol(Symbols.Record, label = null, Modifier.padding(end = 4.dp), size = 18.dp)
            Text(stringResource(R.string.rec), maxLines = 1)
        }
    }
}

/** 録ったものを見せる。その音と重ならないように、見ている間は演奏を止める。 */
@Composable
fun Review(saved: Recording.Saved, isPlaying: Boolean, onToggle: () -> Unit, onClose: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val plays by rememberUpdatedState(isPlaying)
    var isPaused by remember { mutableStateOf(false) }
    LaunchedEffect(saved) {
        // 画面を離れている間に録り終えたら、戻って見える時まで演奏を続ける。
        lifecycle.withStarted {
            if (plays) {
                onToggle()
                isPaused = true
            }
        }
    }
    DisposableEffect(saved) {
        // 画面ごと閉じられた時は、鳴らさない。
        onDispose { if (isPaused && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) onToggle() }
    }
    ReviewScreen(saved, onClose)
}

/** 録れなかったことを、しばらく出す。 */
@Composable
fun RecordingMessage(recording: Recording, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val text = when (recording) {
        Recording.TooShort -> R.string.record_too_short
        Recording.Failed -> R.string.record_failed
        else -> return
    }
    LaunchedEffect(recording) {
        delay(MESSAGE_MILLIS)
        onEnd()
    }
    Text(stringResource(text), modifier.background(Color.Black.copy(alpha = 0.7f)).padding(16.dp), color = Color.White)
}

@Composable
internal fun produceSeconds(read: (Long) -> Int): State<Int> = produceState(read(System.nanoTime())) {
    while (true) {
        value = read(System.nanoTime())
        delay(SECONDS_CHECK_MILLIS)
    }
}

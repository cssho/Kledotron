package io.github.cssho.kledotron

import android.graphics.Color.TRANSPARENT
import android.media.AudioManager
import android.os.Bundle
import android.util.Log
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.audio.EngineStatus
import io.github.cssho.kledotron.audio.NativeEngine
import kotlinx.coroutines.delay

private const val STATUS_POLL_MILLIS = 200L
private const val KEY_WANTS_SOUND = "wantsSound"

class MainActivity : ComponentActivity() {
    /** ユーザーが鳴らしたいかどうか。自分で止めたら、画面に戻っても自動では鳴らさない。 */
    private var wantsSound by mutableStateOf(true)
    private var hasError by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        volumeControlStream = AudioManager.STREAM_MUSIC
        wantsSound = savedInstanceState?.getBoolean(KEY_WANTS_SOUND) ?: true

        setContent {
            LaunchedEffect(Unit) {
                while (true) {
                    if (NativeEngine.currentStatus == EngineStatus.ERROR) {
                        hasError = true
                        wantsSound = false
                    }
                    delay(STATUS_POLL_MILLIS)
                }
            }
            // 画面が消えると音も止まるので、再生中は消さない。
            // Modifier.keepScreenOn は Android 12 の実機で解除されなかったため使わない。
            LaunchedEffect(wantsSound) {
                if (wantsSound) window.addFlags(FLAG_KEEP_SCREEN_ON) else window.clearFlags(FLAG_KEEP_SCREEN_ON)
            }
            MaterialTheme(colorScheme = darkColorScheme()) {
                MainScreen(isPlaying = wantsSound, hasError = hasError, onToggle = ::toggle)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (wantsSound) NativeEngine.start()
    }

    override fun onStop() {
        NativeEngine.stop()
        Log.i("Kledotron", "xrunCount=${NativeEngine.xrunCount()}")
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_WANTS_SOUND, wantsSound)
    }

    private fun toggle() {
        wantsSound = !wantsSound
        hasError = false
        if (wantsSound) NativeEngine.start() else NativeEngine.stop()
    }
}

@Composable
private fun MainScreen(isPlaying: Boolean, hasError: Boolean, onToggle: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            color = Color.White,
            style = MaterialTheme.typography.headlineLarge,
        )
        OutlinedButton(onClick = onToggle) {
            Text(stringResource(if (isPlaying) R.string.stop else R.string.play))
        }
        if (hasError) {
            Text(
                text = stringResource(R.string.audio_error),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.audio.EngineStatus
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.ui.MainScreen
import io.github.cssho.kledotron.ui.rememberWifiScanPermissionFlow
import kotlinx.coroutines.delay

private const val STATUS_POLL_MILLIS = 200L
private const val KEY_WANTS_SOUND = "wantsSound"

class MainActivity : ComponentActivity() {
    private val sources get() = (application as KledotronApp).sources
    private val patchHolder get() = (application as KledotronApp).patchHolder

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
                MainScreen(
                    isPlaying = wantsSound,
                    hasError = hasError,
                    sources = sources,
                    patchHolder = patchHolder,
                    onToggle = ::toggle,
                    onEnableWifiScan = rememberWifiScanPermissionFlow { sources.restart(sources.wifiScan) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        sources.start()
        if (wantsSound) NativeEngine.start()
    }

    override fun onStop() {
        sources.stop()
        NativeEngine.stop()
        Log.i("Kledotron", "xrunCount=${NativeEngine.xrunCount()} peakLoad=${NativeEngine.takePeakLoad()}%")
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

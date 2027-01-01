package io.github.cssho.kledotron

import android.content.Context
import android.graphics.Color.TRANSPARENT
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.ui.KledotronTheme
import io.github.cssho.kledotron.ui.MainScreen
import io.github.cssho.kledotron.ui.PermissionRequest
import io.github.cssho.kledotron.ui.rememberPermissionFlow

private const val KEY_WANTS_SOUND = "wantsSound"

class MainActivity : ComponentActivity() {
    private val sources get() = (application as KledotronApp).sources
    private val settings get() = (application as KledotronApp).settings
    private val midi get() = (application as KledotronApp).midi
    private val sound get() = (application as KledotronApp).sound
    private val playback get() = (application as KledotronApp).playback
    private val caster get() = (application as KledotronApp).caster
    private val studio get() = (application as KledotronApp).studio
    private val samples get() = (application as KledotronApp).samples
    private val patchHolder get() = (application as KledotronApp).patchHolder

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        languageOverride((newBase.applicationContext as KledotronApp).settings.language)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        volumeControlStream = AudioManager.STREAM_MUSIC
        playback.open(savedInstanceState?.getBoolean(KEY_WANTS_SOUND))

        setContent {
            var isShowing by remember { mutableStateOf(false) }
            // 画面が消えると音も止まる設定なら、再生中は消さない。音が続く設定でも、絵を見るショーの間は消さない。
            // Modifier.keepScreenOn は Android 12 の実機で解除されなかったため使わない。
            val keepsScreen = playback.isPlaying && (isShowing || !settings.continuesAway)
            LaunchedEffect(keepsScreen) {
                if (keepsScreen) window.addFlags(FLAG_KEEP_SCREEN_ON) else window.clearFlags(FLAG_KEEP_SCREEN_ON)
            }
            KledotronTheme {
                val enableWifiScan = rememberPermissionFlow(PermissionRequest.WIFI_SCAN) { sources.restart(sources.wifiScan) }
                val enableMicrophone = rememberPermissionFlow(PermissionRequest.MICROPHONE) {
                    settings.hearRoom()
                    sources.microphones.forEach(sources::restart)
                }
                MainScreen(
                    playback = playback,
                    bgm = (application as KledotronApp).bgm,
                    news = (application as KledotronApp).news,
                    sources = sources,
                    patchHolder = patchHolder,
                    settings = settings,
                    midi = midi,
                    sound = sound,
                    studio = studio,
                    samples = samples,
                    onShowing = { isShowing = it },
                    onLanguage = { changeLanguage(settings, it) },
                    onEnable = { if (it in sources.microphones) enableMicrophone() else enableWifiScan() },
                )
            }
        }
    }

    /** Android 12 には、機器の音量をボタンで変えられない端末があるので、開いている間は自分で渡す。 */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val direction = volumeDirection(keyCode)
        if (direction == 0 || !caster.isOn) return super.onKeyDown(keyCode, event)
        caster.stepVolume(direction)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        volumeDirection(keyCode) != 0 && caster.isOn || super.onKeyUp(keyCode, event)

    private fun volumeDirection(keyCode: Int) = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> 1
        KeyEvent.KEYCODE_VOLUME_DOWN -> -1
        else -> 0
    }

    override fun onStart() {
        super.onStart()
        syncLanguage(settings)
        playback.show()
        (application as KledotronApp).refreshSongs()
    }

    override fun onStop() {
        patchHolder.soloOnly(null)
        studio.leave()
        playback.leave()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_WANTS_SOUND, playback.isPlaying)
    }
}

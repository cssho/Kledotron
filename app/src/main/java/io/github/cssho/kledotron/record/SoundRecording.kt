package io.github.cssho.kledotron.record

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.show.Recording

private const val LONGEST_NANOS = 600_000_000_000L
/** 始めるまでの時間。先に作られる音を取りこぼさないようにする。 */
private const val LEAD_NANOS = 400_000_000L
/** 演奏を止めた時に、消えていく音まで録る長さ。 */
private const val FADE_NANOS = 600_000_000L

/**
 * 演奏を、手で止めるまで音だけ録る。
 *
 * 画面や曲を切り替えても続けるように、アプリ全体で 1 つ持つ。関数は、画面のスレッドから呼ぶ。
 */
class SoundRecording(private val context: Context) {
    var state by mutableStateOf<Recording>(Recording.Idle)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val stopAtLimit = Runnable { finish() }
    private var recorder: Recorder? = null

    fun start() {
        // 前の録画を書き終えるまでは、音の受け渡しを使えない。
        if (recorder != null || Recorder.isBusy) return
        val start = System.nanoTime() + LEAD_NANOS
        try {
            val next = Recorder(context, video = null, start, start + LONGEST_NANOS, loops = false) { result ->
                main.post {
                    main.removeCallbacks(stopAtLimit)
                    recorder = null
                    state = Recording.of(result, hasPicture = false)
                }
            }
            recorder = next
            next.start()
            state = Recording.Running
            main.postDelayed(stopAtLimit, (LEAD_NANOS + LONGEST_NANOS) / 1_000_000)
        } catch (error: Exception) {
            // 録音用のコーデックが使えない。
            Log.w("Kledotron", "recording could not start", error)
            state = Recording.Failed
        }
    }

    /** 演奏も止める時は、消えていく音まで録る。 */
    fun finishWithFade() = finish(FADE_NANOS)

    fun finish(tailNanos: Long = 0) {
        if (state != Recording.Running) return
        state = Recording.Saving
        recorder?.finish(tailNanos)
    }

    /** 録った長さ(秒)。 */
    fun seconds(nowNanos: Long): Int =
        ((nowNanos - (recorder?.startNanos ?: nowNanos)) / 1_000_000_000L).coerceAtLeast(0).toInt()

    /** 結果を見終えた後に呼ぶ。 */
    fun dismiss() {
        state = Recording.Idle
    }
}

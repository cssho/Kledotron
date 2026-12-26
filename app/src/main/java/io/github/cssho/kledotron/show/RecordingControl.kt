package io.github.cssho.kledotron.show

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.record.BarGrid
import io.github.cssho.kledotron.record.Recorder

/** 録画を始めるまでの、最低限の時間。先に作られる音を取りこぼさないようにする。 */
private const val LEAD_NANOS = 400_000_000L
/** 録画の準備を始めてから、始まるまでの時間。 */
private const val PREPARE_NANOS = 700_000_000L
/**
 * 小節の頭より、これだけ早く始めて、同じだけ早く終える。
 *
 * AAC の先頭には約 43 ms の無音が入るので、頭から始めると、1 拍目の鳴り始めが欠ける。
 */
private const val HEAD_NANOS = 50_000_000L
private const val LONGEST_SOUND_SECONDS = 600f
/** テンポが遅くなっても、選んだ長さのこの倍までで止める。 */
private const val MOST_STRETCH = 1.5f

/** 録るもの。[seconds] は長さの目安で、動画は近い小節の終わりに合わせる。 */
enum class Take(@param:StringRes val label: Int, val seconds: Float, val hasPicture: Boolean) {
    SHORT(R.string.take_short, 15f, true),
    MIDDLE(R.string.take_middle, 30f, true),
    LONG(R.string.take_long, 60f, true),
    SOUND(R.string.take_sound, LONGEST_SOUND_SECONDS, false),
}

sealed interface Recording {
    data object Idle : Recording

    /** 次の小節の頭を待っている。 */
    data object Waiting : Recording

    data class Running(val take: Take) : Recording

    data object Saving : Recording

    data class Saved(val file: Uri, val hasPicture: Boolean) : Recording

    data object TooShort : Recording

    data object Failed : Recording
}

/**
 * 録画を小節に合わせて始め、終わらせる。
 *
 * [state] は画面のスレッドで変わる。関数は、[seconds] を除いて、絵を描くスレッドから呼ぶ。
 */
class RecordingControl(private val context: Context) {
    var state by mutableStateOf<Recording>(Recording.Idle)
        private set

    val grid = BarGrid()

    private val main = Handler(Looper.getMainLooper())
    private var waiting: Take? = null
    private var firstBar: Int? = null
    private var lastBar: Int? = null
    private var latestEnd = 0L

    /** 今の録画。絵を描き込む間だけ持つ。 */
    @Volatile
    var recorder: Recorder? = null
        private set

    fun request(take: Take, nowNanos: Long) {
        if (waiting != null || recorder != null) return
        waiting = take
        firstBar = if (take.hasPicture && grid.isRunning(nowNanos)) grid.barAfter(nowNanos + PREPARE_NANOS) else null
        show(Recording.Waiting)
    }

    /** 毎回の描画の前に呼ぶ。録画を始める時は、絵を描き込む場所を [open] に渡す。 */
    fun advance(nowNanos: Long, open: (Surface) -> Unit) {
        waiting?.let { take -> startWhenReady(take, nowNanos, open) }
        val recorder = recorder ?: return
        val end = lastBar
        // テンポが変わっても、小節の終わりで止まるように、終わりを計算し直す。
        if (end != null && grid.isRunning(nowNanos)) recorder.endNanos = minOf(edgeOf(end), latestEnd)
        if (nowNanos >= recorder.endNanos && recorder.surface == null) finish()
    }

    private fun startWhenReady(take: Take, nowNanos: Long, open: (Surface) -> Unit) {
        val bar = firstBar?.takeIf { grid.isRunning(nowNanos) }
        val start = if (bar != null) edgeOf(bar) else nowNanos + LEAD_NANOS
        if (start - nowNanos > PREPARE_NANOS) return
        waiting = null
        lastBar = bar?.let { it + grid.barsIn(take.seconds) }
        val end = lastBar?.let(::edgeOf) ?: (start + (take.seconds * 1e9f).toLong())
        latestEnd = start + (take.seconds * MOST_STRETCH * 1e9f).toLong()
        try {
            val next = Recorder(context, ShowSize.takeIf { take.hasPicture }, start, end) { result -> main.post { finished(result, take) } }
            next.surface?.let(open)
            recorder = next
            next.start()
            show(Recording.Running(take))
        } catch (error: Exception) {
            // 録画用のコーデックが使えない。
            Log.w("Kledotron", "recording could not start", error)
            show(Recording.Failed)
        }
    }

    private fun edgeOf(bar: Int) = grid.timeOf(bar) - HEAD_NANOS

    /** 今までの分を保存して終える。まだ始まっていなければ、取りやめる。 */
    fun finish() {
        if (waiting != null) {
            waiting = null
            show(Recording.Idle)
        }
        recorder?.let {
            recorder = null
            it.finish()
            // 失敗した時は、もう結果が出ている。
            main.post { if (state is Recording.Running) state = Recording.Saving }
        }
    }

    /** 動画なら残り、音声なら録った長さ(秒)。どのスレッドから呼んでもよい。 */
    fun seconds(nowNanos: Long): Int {
        val recorder = recorder ?: return 0
        val left = if (recorder.surface != null) recorder.endNanos - maxOf(nowNanos, recorder.startNanos) else nowNanos - recorder.startNanos
        return (left / 1_000_000_000L).coerceAtLeast(0).toInt()
    }

    /** 結果を見終えた後に、画面のスレッドから呼ぶ。 */
    fun dismiss() {
        state = Recording.Idle
    }

    private fun finished(result: Recorder.Result, take: Take) {
        state = when (result) {
            is Recorder.Result.Saved -> Recording.Saved(result.file, take.hasPicture)
            Recorder.Result.TooShort -> Recording.TooShort
            Recorder.Result.Failed -> Recording.Failed
        }
    }

    private fun show(next: Recording) {
        main.post { state = next }
    }
}

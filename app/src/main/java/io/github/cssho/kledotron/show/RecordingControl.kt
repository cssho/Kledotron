package io.github.cssho.kledotron.show

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.record.BarGrid
import io.github.cssho.kledotron.record.Recorder
import kotlin.math.ceil

/** 演奏が止まっている時に、録画を始めるまでの時間。先に作られる音を取りこぼさないようにする。 */
private const val LEAD_NANOS = 400_000_000L
/** 録画の準備を始めてから、始まるまでの時間。 */
private const val PREPARE_NANOS = 1_200_000_000L
/** 曲の頭より、これだけ早く始めて、同じだけ早く終える。1 拍目の鳴り始めが欠けないようにする。 */
private const val HEAD_NANOS = 50_000_000L
private const val LONGEST_SECONDS = 180f
private val ROUNDS = listOf(1, 2, 4, 8)
/** 曲の頭までに、効きを消す長さのほかに要る余裕(ステップ)。 */
private const val LOOP_SPARE_STEPS = 4
/** テンポが遅くなっても、選んだ長さのこの倍までで止める。 */
private const val MOST_STRETCH = 1.5f

/** 曲の頭から、[period] ステップの 1 周を [rounds] 回録る。[seconds] は、選んだ時のテンポでの長さ。 */
data class Loop(val period: Int, val rounds: Int, val seconds: Float) {
    val length get() = period * rounds
}

/** 選べる長さ。1 周が長い曲では、長すぎるものを除く。 */
fun loopsFor(period: Int, stepsPerSecond: Float): List<Loop> =
    ROUNDS.map { Loop(period, it, it * period / stepsPerSecond) }.filter { it.rounds == 1 || it.seconds <= LONGEST_SECONDS }

sealed interface Recording {
    data object Idle : Recording

    /** 曲の頭を待っている。 */
    data object Waiting : Recording

    data object Running : Recording

    data object Saving : Recording

    data class Saved(val file: Uri, val hasPicture: Boolean) : Recording

    data object TooShort : Recording

    data object Failed : Recording

    companion object {
        fun of(result: Recorder.Result, hasPicture: Boolean) = when (result) {
            is Recorder.Result.Saved -> Saved(result.file, hasPicture)
            Recorder.Result.TooShort -> TooShort
            Recorder.Result.Failed -> Failed
        }
    }
}

/**
 * 録画を曲の頭に合わせて始め、終わらせる。
 *
 * @param keptSources ループの両端でも効きを弱めないソース。番号のビットを立てる。
 *
 * [state] は画面のスレッドで変わる。関数は、[seconds] と [secondsToStart] を除いて、絵を描くスレッドから呼ぶ。
 */
class RecordingControl(private val context: Context, private val keptSources: Int) {
    var state by mutableStateOf<Recording>(Recording.Idle)
        private set

    val grid = BarGrid()

    private val main = Handler(Looper.getMainLooper())
    private var waiting: Loop? = null
    private var firstStep: Int? = null
    private var lastStep: Int? = null
    private var loopSteps: Int? = null
    private var latestEnd = 0L

    @Volatile
    private var startNanos = 0L

    /** 今の録画。絵を描き込む間だけ持つ。 */
    @Volatile
    var recorder: Recorder? = null
        private set

    /** くり返し再生した時につながるように、曲の頭から [loop] を録る。演奏していない時は、同じ長さをすぐに録る。 */
    fun request(loop: Loop, nowNanos: Long) {
        if (waiting != null || recorder != null) return
        waiting = loop
        val isRunning = grid.isRunning(nowNanos)
        loopSteps = if (isRunning) loop.length else null
        firstStep = if (isRunning) startLoop(loop, nowNanos) else null
        startNanos = firstStep?.let(::edgeOf) ?: 0
        show(Recording.Waiting)
    }

    /** 効きを消す時間を空けて、次に曲の頭へ戻る所から始める。 */
    private fun startLoop(loop: Loop, nowNanos: Long): Int {
        val made = NativeEngine.songStep()
        val start = Math.floorDiv(made + LOOP_LEAD_STEPS + LOOP_SPARE_STEPS + loop.period - 1, loop.period) * loop.period
        NativeEngine.setLoop(start, loop.length, keptSources)
        return start - grid.songOffset(nowNanos, made)
    }

    /** ループを録る間の、[atNanos] に聞こえる位置。録画の頭を 0 とする。 */
    fun loopStepAt(atNanos: Long): Float? {
        val first = firstStep
        if (loopSteps == null || first == null) return null
        return (grid.stepAt(atNanos) - first).toFloat()
    }

    val loopLength get() = (loopSteps ?: 0).toFloat()

    /** 毎回の描画の前に呼ぶ。録画を始める時は、絵を描き込む場所を [open] に渡す。 */
    fun advance(nowNanos: Long, open: (Surface) -> Unit) {
        waiting?.let { loop -> startWhenReady(loop, nowNanos, open) }
        val recorder = recorder ?: return
        val end = lastStep
        // テンポが変わっても、曲の終わりで止まるように、終わりを計算し直す。
        if (end != null && grid.isRunning(nowNanos)) recorder.endNanos = minOf(edgeOf(end), latestEnd)
    }

    private fun startWhenReady(loop: Loop, nowNanos: Long, open: (Surface) -> Unit) {
        val first = firstStep?.takeIf { grid.isRunning(nowNanos) }
        val start = if (first != null) edgeOf(first) else nowNanos + LEAD_NANOS
        startNanos = start
        if (start - nowNanos > PREPARE_NANOS) return
        waiting = null
        lastStep = first?.let { it + loop.length }
        val length = (loop.seconds * 1e9f).toLong()
        val end = lastStep?.let(::edgeOf) ?: (start + length)
        latestEnd = start + (maxOf(length, end - start) * MOST_STRETCH).toLong()
        try {
            // 演奏が止まっていると、曲の長さで切れない。
            val next = Recorder(context, ShowSize, start, end, loops = first != null) { result -> main.post { finished(result) } }
            next.surface?.let(open)
            recorder = next
            next.start()
            show(Recording.Running)
        } catch (error: Exception) {
            // 録画用のコーデックが使えない。
            Log.w("Kledotron", "recording could not start", error)
            finish()
            show(Recording.Failed)
        }
    }

    private fun edgeOf(step: Int) = grid.timeOfStep(step) - HEAD_NANOS

    /** 今までの分を保存して終える。まだ始まっていなければ、取りやめる。 */
    fun finish() {
        if (loopSteps != null) NativeEngine.setLoop(0, 0, 0)
        loopSteps = null
        if (waiting != null) {
            waiting = null
            show(Recording.Idle)
        }
        recorder?.let {
            recorder = null
            it.finish()
            // 失敗した時は、もう結果が出ている。
            main.post { if (state == Recording.Running) state = Recording.Saving }
        }
    }

    /** 始まるまでの残り(秒、切り上げ)。どのスレッドから呼んでもよい。 */
    fun secondsToStart(nowNanos: Long): Int = ceil((startNanos - nowNanos).coerceAtLeast(0) / 1e9).toInt()

    /** 終わりまでの残り(秒)。どのスレッドから呼んでもよい。 */
    fun seconds(nowNanos: Long): Int {
        val recorder = recorder ?: return 0
        val left = recorder.endNanos - maxOf(nowNanos, recorder.startNanos)
        return (left / 1_000_000_000L).coerceAtLeast(0).toInt()
    }

    /** 結果を見終えた後に、画面のスレッドから呼ぶ。 */
    fun dismiss() {
        state = Recording.Idle
    }

    private fun finished(result: Recorder.Result) {
        state = Recording.of(result, hasPicture = true)
    }

    private fun show(next: Recording) {
        main.post { state = next }
    }
}

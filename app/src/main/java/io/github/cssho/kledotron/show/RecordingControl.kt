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
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.record.BarGrid
import io.github.cssho.kledotron.record.Recorder
import kotlin.math.ceil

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
private const val STEPS_PER_BAR = 16
private const val LONGEST_SOUND_SECONDS = 600f
private const val LONGEST_VIDEO_SECONDS = 180f
private val ROUNDS = listOf(1, 2, 4, 8)
/** ループの頭までに、効きを消す長さのほかに要る余裕(ステップ)。 */
private const val LOOP_SPARE_STEPS = 4
/** テンポが遅くなっても、選んだ長さのこの倍までで止める。 */
private const val MOST_STRETCH = 1.5f

/** 録るもの。[seconds] は長さの目安で、動画は近い小節の終わりに合わせる。 */
enum class Take(@param:StringRes val label: Int, val seconds: Float, val hasPicture: Boolean) {
    SHORT(R.string.take_short, 15f, true),
    MIDDLE(R.string.take_middle, 30f, true),
    LONG(R.string.take_long, 60f, true),
    SOUND(R.string.take_sound, LONGEST_SOUND_SECONDS, false),
}

/** 曲の頭から、[period] ステップの 1 周を [rounds] 回録る。 */
data class Loop(val period: Int, val rounds: Int) {
    val length get() = period * rounds
}

/** 選べる回数。1 周が長い曲では、長すぎるものを除く。 */
fun roundsFor(period: Int, stepsPerSecond: Float, hasPicture: Boolean): List<Int> {
    val longest = if (hasPicture) LONGEST_VIDEO_SECONDS else LONGEST_SOUND_SECONDS
    return ROUNDS.filter { it == 1 || it * period / stepsPerSecond <= longest }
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
 * @param keptSources ループの両端でも効きを弱めないソース。番号のビットを立てる。
 *
 * [state] は画面のスレッドで変わる。関数は、[seconds] と [secondsToStart] を除いて、絵を描くスレッドから呼ぶ。
 */
class RecordingControl(private val context: Context, private val keptSources: Int) {
    var state by mutableStateOf<Recording>(Recording.Idle)
        private set

    val grid = BarGrid()

    private val main = Handler(Looper.getMainLooper())
    private var waiting: Take? = null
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

    /** @param loop くり返した時につながるように、曲の周期に合わせて録る。null か、演奏していない時は、[take] に近い長さにする。 */
    fun request(take: Take, loop: Loop?, nowNanos: Long) {
        if (waiting != null || recorder != null) return
        waiting = take
        val ready = nowNanos + PREPARE_NANOS
        val isRunning = grid.isRunning(nowNanos)
        loopSteps = loop?.length?.takeIf { isRunning }
        firstStep = when {
            !isRunning -> null
            loop != null -> startLoop(loop, nowNanos)
            take.hasPicture -> grid.barAfter(ready) * STEPS_PER_BAR
            else -> null
        }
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
        waiting?.let { take -> startWhenReady(take, nowNanos, open) }
        val recorder = recorder ?: return
        val end = lastStep
        // テンポが変わっても、小節の終わりで止まるように、終わりを計算し直す。
        if (end != null && grid.isRunning(nowNanos)) recorder.endNanos = minOf(edgeOf(end), latestEnd)
        if (nowNanos >= recorder.endNanos && recorder.surface == null) finish()
    }

    private fun startWhenReady(take: Take, nowNanos: Long, open: (Surface) -> Unit) {
        val first = firstStep?.takeIf { grid.isRunning(nowNanos) }
        val start = if (first != null) edgeOf(first) else nowNanos + LEAD_NANOS
        startNanos = start
        if (start - nowNanos > PREPARE_NANOS) return
        waiting = null
        lastStep = first?.let { it + (loopSteps ?: (grid.barsIn(take.seconds) * STEPS_PER_BAR)) }
        val end = lastStep?.let(::edgeOf) ?: (start + (take.seconds * 1e9f).toLong())
        latestEnd = start + (maxOf((take.seconds * 1e9f).toLong(), end - start) * MOST_STRETCH).toLong()
        // 演奏が止まっていると、曲の長さで切れない。
        val loops = first != null && loopSteps != null
        try {
            val next = Recorder(context, ShowSize.takeIf { take.hasPicture }, start, end, loops) { result -> main.post { finished(result, take) } }
            next.surface?.let(open)
            recorder = next
            next.start()
            show(Recording.Running(take))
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
            main.post { if (state is Recording.Running) state = Recording.Saving }
        }
    }

    /** 始まるまでの残り(秒、切り上げ)。どのスレッドから呼んでもよい。 */
    fun secondsToStart(nowNanos: Long): Int = ceil((startNanos - nowNanos).coerceAtLeast(0) / 1e9).toInt()

    /** 終わりが決まっていれば残り、手で止める録音なら録った長さ(秒)。どのスレッドから呼んでもよい。 */
    fun seconds(nowNanos: Long): Int {
        val recorder = recorder ?: return 0
        val left = if (recorder.surface != null || recorder.loops) recorder.endNanos - maxOf(nowNanos, recorder.startNanos) else nowNanos - recorder.startNanos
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

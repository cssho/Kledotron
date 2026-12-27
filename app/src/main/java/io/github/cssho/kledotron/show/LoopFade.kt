package io.github.cssho.kledotron.show

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

/** 頭の前で、効きを消していく長さ。 */
const val LOOP_LEAD_STEPS = 16
private const val SETTLE_STEPS = 4f
private const val TURN = 2 * PI.toFloat()

/**
 * くり返す録画の頭から数えた [step] での、センサーなどの効き(0〜1)。[length] は録画の長さ。
 *
 * 音も同じ式で動かすので、変える時は `loop_fade.rs` も直す。
 */
fun shareAt(step: Float, length: Float): Float {
    val quarter = length / 4f
    val fadeIn = minOf(quarter, 16f)
    if (step < 0f) return 1f - smooth((step + LOOP_LEAD_STEPS) / (LOOP_LEAD_STEPS - SETTLE_STEPS))
    if (step >= length) return smooth((step - length) / fadeIn)
    val fadeOut = minOf(quarter, 32f)
    val settled = length - minOf(SETTLE_STEPS, length / 8f)
    return minOf(smooth(step / fadeIn), 1f - smooth((step - settled + fadeOut) / fadeOut))
}

private fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/**
 * 時間とともに進む、揺れや流れの位置。
 *
 * くり返す録画では、どの速さの動きも 1 周でちょうど元の位置に戻るように、速さを少しだけ変える。
 */
class Flow {
    /** 進んだ時間(秒)。 */
    var now = 0f
        private set
    private var origin = 0f
    private var length = 0f
    private var progress = 0f

    fun advance(seconds: Float) {
        now += seconds
    }

    /** 今の位置から、[seconds] で元に戻る動きにする。 */
    fun startLoop(seconds: Float) {
        origin = now
        length = seconds
        progress = 0f
    }

    /** [progress] は、[startLoop] からの進み(1 で 1 周)。 */
    fun moveLoop(progress: Float) {
        this.progress = progress
    }

    fun endLoop() {
        length = 0f
    }

    /** 1 秒に [rate] ラジアン進む角度。 */
    fun angle(rate: Float): Float =
        if (length == 0f) now * rate else origin * rate + TURN * round(rate * length / TURN) * progress

    /** 1 秒に [rate] 回くり返す動きの位置。整数の分は、回った回数。 */
    fun cycles(rate: Float): Float = if (length == 0f) now * rate else origin * rate + round(rate * length) * progress

    /** [cycles] で [start] から進んだ回数を、録画のたびに同じ順で並ぶ番号にする。 */
    fun lapOf(rate: Float, start: Float): Float {
        val lap = floor(cycles(rate) + start)
        if (length == 0f) return lap
        val first = floor(origin * rate + start)
        return first + (lap - first).mod(round(rate * length).coerceAtLeast(1f))
    }
}

/**
 * センサーで回った角度。[unit] 回ると、同じ絵になる。
 *
 * くり返す録画の両端では、効きと一緒に、一番近い同じ絵の角度へ戻す。
 */
class Wander(private val unit: Float) {
    private var raw = 0f
    private var home = 0f
    private var lastShare = 1f

    var angle = 0f
        private set

    fun advance(change: Float, share: Float) {
        if (share == 0f) {
            raw = 0f
            home = 0f
        } else if (lastShare == 1f && share < 1f) {
            home = (raw / unit).roundToInt() * unit
        }
        raw += change * share
        lastShare = share
        val all = home + (raw - home) * share
        angle = all - round(all / unit) * unit
        if (share == 1f && home == 0f) {
            // 長く使っても、細かさを失わないようにする。
            raw = angle
        }
    }
}

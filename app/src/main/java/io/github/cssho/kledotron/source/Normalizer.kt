package io.github.cssho.kledotron.source

import kotlin.math.exp

/**
 * 生の値を、直近の最小値と最大値に合わせて 0〜1 にそろえ、急な変化をならす。
 *
 * @param minSpan 範囲の最小幅。静止中のわずかな揺れが 0〜1 いっぱいに拡大されるのを防ぐ。
 * @param shrinkSeconds 範囲が現在値の側へ縮む速さ(時定数)。
 * @param slewSeconds 出力が目標値に追いつく速さ(時定数)。大きいほど滑らか。
 * @param bounds 生の値がとりうる範囲。最小幅を確保する時に、この外へ広げない。
 * @param restsAtLow 静止時の値を 0 とみなす。false なら、動きがない間は真ん中に落ち着く。
 */
class Normalizer(
    val minSpan: Float,
    private val shrinkSeconds: Float,
    private val slewSeconds: Float,
    private val bounds: ClosedFloatingPointRange<Float> = Float.NEGATIVE_INFINITY..Float.POSITIVE_INFINITY,
    private val restsAtLow: Boolean = false,
) {
    private var low = Float.NaN
    private var high = Float.NaN

    /** 決めておくと、片側だけに動かした後でも、この値がいつも 0.5 になる。 */
    @Volatile
    var center: Float? = null

    var value = 0.5f
        private set

    /** 前回から [seconds] 秒たった時点の生の値を与え、0〜1 の値を返す。異常値は無視する。 */
    fun update(raw: Float, seconds: Float): Float {
        if (!raw.isFinite()) return value
        val isFirst = low.isNaN()
        if (isFirst) {
            low = raw
            high = raw
        }
        low = minOf(low, raw)
        high = maxOf(high, raw)
        val shrink = approach(seconds, shrinkSeconds)
        low += (raw - low) * shrink
        high += (raw - high) * shrink
        keepMinSpan()

        val center = center
        val target = if (center == null) {
            (raw - low) / (high - low)
        } else {
            0.5f + (raw - center) / (2 * maxOf(center - low, high - center))
        }.coerceIn(0f, 1f)
        value = if (isFirst) target else value + (target - value) * approach(seconds, slewSeconds)
        return value
    }

    private fun keepMinSpan() {
        if (high - low >= minSpan) return
        if (restsAtLow) {
            high = low + minSpan
            return
        }
        val center = (low + high) / 2
        low = center - minSpan / 2
        high = center + minSpan / 2
        if (low < bounds.start) {
            low = bounds.start
            high = low + minSpan
        } else if (high > bounds.endInclusive) {
            high = bounds.endInclusive
            low = high - minSpan
        }
    }

    /** 更新の間隔が違っても同じ速さで近づくように、経過時間から割合を求める。 */
    private fun approach(seconds: Float, timeConstant: Float) = 1f - exp(-seconds / timeConstant)
}

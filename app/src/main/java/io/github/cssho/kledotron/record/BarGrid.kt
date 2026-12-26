package io.github.cssho.kledotron.record

import kotlin.math.ceil
import kotlin.math.roundToInt

private const val STEPS = 16
/** これだけ位置が届かなければ、演奏が止まっているとみなす。 */
private const val STALE_NANOS = 500_000_000L

/** 小節の頭が、いつ耳に届くかを計算する。テンポは演奏中に変わるので、使うたびに計算し直す。 */
class BarGrid {
    /** 最初に位置が届いてから進んだステップ。16 の倍数が、小節の頭になる。 */
    private var steps = 0.0
    private var nanos = Long.MIN_VALUE
    private var movedAt = Long.MIN_VALUE
    private var pace = 0f

    /** [position] は、[atNanos] に聞こえる音の、小節の中での位置。 */
    fun mark(atNanos: Long, position: Float, stepsPerSecond: Float) {
        val moved = (position - steps).mod(STEPS.toDouble())
        if (nanos == Long.MIN_VALUE) steps = position.toDouble() else steps += moved
        if (moved > 0 && nanos != Long.MIN_VALUE) movedAt = atNanos
        nanos = atNanos
        pace = stepsPerSecond
    }

    fun isRunning(nowNanos: Long) = movedAt != Long.MIN_VALUE && nowNanos - movedAt < STALE_NANOS && pace > 0f

    /** [afterNanos] より後で最初の、小節の番号。 */
    fun barAfter(afterNanos: Long): Int = ceil((steps + (afterNanos - nanos) / 1e9 * pace) / STEPS).toInt()

    fun timeOf(bar: Int): Long = nanos + ((bar.toDouble() * STEPS - steps) / pace * 1e9).toLong()

    /** [seconds] に一番近い小節の数。少なくとも 1 小節。 */
    fun barsIn(seconds: Float): Int = (seconds * pace / STEPS).roundToInt().coerceAtLeast(1)
}

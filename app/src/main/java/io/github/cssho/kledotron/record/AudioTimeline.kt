package io.github.cssho.kledotron.record

import kotlin.math.abs

/** これより小さいずれは、時計のぶれとみなしてそのままつなぐ(秒)。 */
private const val JITTER_SECONDS = 0.04
/** 音がこれだけ来なければ、止まっているとみなして無音で埋める(秒)。 */
private const val PATIENCE_SECONDS = 1.0

/** 届いた音をどう書くか。[silence] フレームの無音の後に、[from] から [count] フレームを書く。 */
data class Placement(val silence: Int, val from: Int, val count: Int)

/**
 * 録音の中で、届いた音を置く位置を決める。
 *
 * 音の出力が途中で止まったり開き直されたりしても、絵とずれないように、空いた所を無音で埋める。
 */
class AudioTimeline(private val startNanos: Long, private val rate: Int) {
    /** 書いたフレーム数。書くたびに、呼ぶ側が進める。 */
    var frames = 0L

    /** [nanos] から始まる [count] フレームの置き方。 */
    fun place(nanos: Long, count: Int, endNanos: Long): Placement {
        val wanted = positionOf(nanos)
        val isNear = frames > 0 && abs(wanted - frames) < JITTER_SECONDS * rate
        val gap = if (isNear) 0 else wanted - frames
        val silence = gap.coerceAtLeast(0)
        val from = (-gap).coerceIn(0, count.toLong())
        val room = (positionOf(endNanos) - frames).coerceAtLeast(0)
        val silenceInside = silence.coerceAtMost(room)
        val kept = (count - from).coerceAtMost(room - silenceInside)
        return Placement(silenceInside.toInt(), from.toInt(), kept.toInt())
    }

    /** 音が来ないまま [nowNanos] になった時に、無音で埋めるフレーム数。 */
    fun missingAt(nowNanos: Long, endNanos: Long): Int {
        val now = positionOf(minOf(nowNanos, endNanos + (PATIENCE_SECONDS * 1e9).toLong()))
        if (now - frames <= PATIENCE_SECONDS * rate) return 0
        val until = now - (PATIENCE_SECONDS * rate / 2).toLong()
        return (minOf(until, positionOf(endNanos)) - frames).coerceAtLeast(0).toInt()
    }

    fun isOver(endNanos: Long) = frames >= positionOf(endNanos)

    /** [positionOf] が [frame] になる、最初の時刻。 */
    fun nanosOf(frame: Long) = startNanos - Math.floorDiv(-frame * 1_000_000_000L, rate.toLong())

    fun positionOf(nanos: Long) = Math.floorDiv((nanos - startNanos) * rate, 1_000_000_000L)
}

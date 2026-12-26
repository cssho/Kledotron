package io.github.cssho.kledotron.ui

import kotlin.math.abs

const val STEPS_PER_BAR = 16f

/** 位置のずれを直す速さ(1 秒あたり)。大きいほど早く合うが、音声側の更新の粗さが見えやすい。 */
private const val CORRECTION_PER_SECOND = 4f
/** これよりずれたら、曲の切り替えなどとみなして一度に合わせる(16 分音符の数)。 */
private const val JUMP_STEPS = 1.5f
private const val LONGEST_GAP_SECONDS = 0.25f

/**
 * 画面に見せる、小節の中での位置。
 *
 * 音声側の位置は、音をまとめて作るたびに飛び飛びに進む。そのまま見せるとカクつくので、
 * テンポに合わせて自分で進めながら、少しずつ音声側に合わせる。
 */
class BarClock {
    var position = 0f
        private set
    private var lastNanos = 0L

    fun advance(nowNanos: Long, measured: Float, stepsPerSecond: Float) {
        val seconds = (nowNanos - lastNanos) / 1e9f
        lastNanos = nowNanos
        val predicted = position + stepsPerSecond * seconds
        val error = (measured - predicted + STEPS_PER_BAR / 2).mod(STEPS_PER_BAR) - STEPS_PER_BAR / 2
        val isLost = seconds !in 0f..LONGEST_GAP_SECONDS || abs(error) > JUMP_STEPS
        val correction = if (isLost) error else error * (CORRECTION_PER_SECOND * seconds).coerceAtMost(1f)
        position = (predicted + correction).mod(STEPS_PER_BAR)
    }
}

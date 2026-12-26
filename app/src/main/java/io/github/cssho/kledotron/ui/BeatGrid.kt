package io.github.cssho.kledotron.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** 一度に見える拍の数。 */
private const val VISIBLE_BEATS = 8
private const val BEATS_PER_BAR = 4
private const val STEPS_PER_BEAT = 4
/** 大きいほど奥が詰まり、深く見える。 */
private const val DEPTH = 5f
private const val COLUMNS = 6

/** 奥行きのある線の 1 本。[y] は奥の端が 0、手前の端が 1。 */
class BeatLine(val y: Float, val isBarStart: Boolean)

/**
 * 拍の線の位置。どの線も、その拍が鳴る瞬間に手前の端へ届く。
 *
 * @param barPosition 小節の中での位置。単位は 16 分音符。
 */
fun beatLines(barPosition: Float): List<BeatLine> {
    val beat = barPosition / STEPS_PER_BEAT
    val next = ceil(beat).toInt()
    return List(VISIBLE_BEATS) { i ->
        val number = next + i
        val distance = (number - beat) / VISIBLE_BEATS
        BeatLine(perspective(distance), number % BEATS_PER_BAR == 0)
    }
}

/** 手前(0)から奥(1)までの距離を、画面での高さに直す。 */
private fun perspective(distance: Float): Float {
    val farthest = 1f / (1f + DEPTH)
    return (1f / (1f + DEPTH * distance) - farthest) / (1f - farthest)
}

/** 拍ごとに手前へ流れるグリッド。 */
fun GlowScope.beatGrid(barPosition: Float) {
    val size = scope.size
    val sinceBeat = (barPosition / STEPS_PER_BEAT).mod(1f)
    val pulse = (1f - sinceBeat) * (1f - sinceBeat)
    for (i in -COLUMNS..COLUMNS) {
        val x = i.toFloat() / COLUMNS
        val top = Offset(size.width * (0.5f + x * 0.5f), 0f)
        val bottom = Offset(size.width * (0.5f + x * 0.5f * (1f + DEPTH)), size.height)
        line(top, bottom, EnvironmentColor, 0.16f + 0.12f * pulse, 1.dp)
    }
    for (beat in beatLines(barPosition)) {
        val y = size.height * beat.y
        // 奥の線は暗くして、現れる瞬間を目立たせない。
        val strength = (if (beat.isBarStart) 0.75f else 0.35f) * (0.15f + 0.85f * beat.y)
        line(Offset(0f, y), Offset(size.width, y), EnvironmentColor, strength, 1.dp)
    }
}

package io.github.cssho.kledotron.show

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 演奏の 2 色。[second] は、高い音や奥の光に使う、少しずらした色。 */
data class ShowColors(val main: Tint, val second: Tint)

/** シアン(環境)とオレンジ(指)の色相と、その前後の使わない幅(度)。 */
private val RESERVED_HUES = listOf(186f, 34f)
private const val RESERVED_WIDTH = 24f
private const val SECOND_TURN = 38f
private const val PITCH_CLASSES = 12

/** パッチの色 [rgb] から決める。色のないパッチは、キーのルート [root] から決める。 */
fun showColors(rgb: Int?, root: Int): ShowColors {
    val hue = rgb?.let(::hueOf) ?: hueOfRoot(root)
    val saturation = rgb?.let(::saturationOf) ?: 0.75f
    // ずらした先が決まった意味の色に当たる時は、反対へずらす。
    val second = listOf(hue + SECOND_TURN, hue - SECOND_TURN).maxBy(::distanceFromReserved)
    return ShowColors(tintOf(hue, saturation), tintOf(second, saturation))
}

/** 決まった意味を持つ色相を飛ばして、12 音を均等に並べる。 */
private fun hueOfRoot(root: Int): Float {
    val free = generateSequence(0f) { it + 1f }.takeWhile { it < 360f }
        .filter { distanceFromReserved(it) >= RESERVED_WIDTH }.toList()
    return free[root.mod(PITCH_CLASSES) * free.size / PITCH_CLASSES]
}

private fun distanceFromReserved(hue: Float) = RESERVED_HUES.minOf { abs((hue - it + 540f).mod(360f) - 180f) }

private fun channels(rgb: Int) = floatArrayOf((rgb shr 16 and 0xFF) / 255f, (rgb shr 8 and 0xFF) / 255f, (rgb and 0xFF) / 255f)

private fun hueOf(rgb: Int): Float {
    val (red, green, blue) = channels(rgb)
    val most = max(red, max(green, blue))
    val span = most - min(red, min(green, blue))
    if (span == 0f) return 0f
    val sixth = when (most) {
        red -> (green - blue) / span
        green -> (blue - red) / span + 2f
        else -> (red - green) / span + 4f
    }
    return (sixth * 60f).mod(360f)
}

private fun saturationOf(rgb: Int): Float {
    val (red, green, blue) = channels(rgb)
    val most = max(red, max(green, blue))
    return if (most == 0f) 0f else 1f - min(red, min(green, blue)) / most
}

/** 一番明るい成分が 1 になる色。 */
private fun tintOf(hue: Float, saturation: Float): Tint {
    fun channel(offset: Float): Float {
        val k = (offset + hue / 60f).mod(6f)
        return 1f - saturation * min(k, 4f - k).coerceIn(0f, 1f)
    }
    return Tint(channel(5f), channel(3f), channel(1f))
}

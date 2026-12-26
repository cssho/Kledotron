package io.github.cssho.kledotron.source

import android.view.Surface
import kotlin.math.sqrt

private const val GRAVITY = 9.81f

/** 画面を見て右へ傾けると大きくなる、-1〜1 の値。[rotation] は `Surface.ROTATION_*`。 */
fun tiltSideways(x: Float, y: Float, rotation: Int): Float = when (rotation) {
    Surface.ROTATION_90 -> y
    Surface.ROTATION_180 -> x
    Surface.ROTATION_270 -> -y
    else -> -x
} / GRAVITY

/** 画面の上側を起こすと大きくなる、-1〜1 の値。 */
fun tiltForward(x: Float, y: Float, rotation: Int): Float = when (rotation) {
    Surface.ROTATION_90 -> x
    Surface.ROTATION_180 -> -y
    Surface.ROTATION_270 -> -x
    else -> y
} / GRAVITY

private const val WEAKEST_DBM = -90f
private const val STRONGEST_DBM = -35f
/** 弱い電波の声部も、消えずに薄く鳴らす。 */
private const val QUIETEST_VOICE = 0.2f

/** 電波の強さ(dBm)を、強い順の声部の音量に直す。 */
fun chordLevels(dbm: List<Int>): FloatArray = dbm
    .sortedDescending()
    .map { ((it - WEAKEST_DBM) / (STRONGEST_DBM - WEAKEST_DBM)).coerceIn(QUIETEST_VOICE, 1f) }
    .toFloatArray()

/** 0〜1 の値を、静止位置からの動きに直す。 */
fun contributionOf(value: Float, restsAtCenter: Boolean): Float = if (restsAtCenter) value * 2f - 1f else value

fun magnitude(v: FloatArray): Float = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

/** 取れている値だけの平均。1 つもなければ null。 */
fun averageOfAvailable(values: List<Float?>): Float? =
    values.filterNotNull().takeIf { it.isNotEmpty() }?.average()?.toFloat()

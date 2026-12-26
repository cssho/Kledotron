package io.github.cssho.kledotron.show

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

private const val MOST_DROPS = 150
private const val USUAL_DROPS = 80f
/** 1 滴の時間のうち、落ちている割合。残りは波紋になる。 */
private const val FALLING = 0.4f
private const val RIPPLE_POINTS = 18
private const val TOP = 1.15f

/** 降る雨と、水面の波紋。音色の「雨」があるパッチだけに降る。拍とは関係なく降る。 */
fun rain(light: Light, stage: Stage) {
    if (stage.rain <= 0f) return
    val drops = (USUAL_DROPS * stage.rain * 2f.pow(stage.rainForce * 1.3f)).coerceAtMost(MOST_DROPS.toFloat())
    val slant = 0.05f + stage.tiltSide * 0.35f
    val tint = stage.tint.toward(Tint.White, 0.3f)
    for (i in 0 until MOST_DROPS) {
        // 雨足が変わる時は、端の 1 滴から薄く増減する。
        val presence = (drops - i).coerceIn(0f, 1f)
        if (presence == 0f) break
        val time = stage.flow / (0.9f + 0.6f * scatter(i, 0.754878f)) + scatter(i, 0.569840f)
        val turn = floor(time)
        val phase = time - turn
        // 手前(画面の下)に落ちるものほど大きく、明るい。
        val near = random(i, turn, 0f)
        val landX = (random(i, turn, 0.5f) * 2f - 1f) * (HALF_WIDTH + 0.1f)
        val landY = -0.3f - 0.65f * near
        val strength = presence * (0.35f + 0.65f * near)
        if (phase < FALLING) {
            val length = 0.16f + 0.24f * near
            val y = TOP + (landY - TOP) * phase / FALLING
            val high = (y + length).coerceAtLeast(landY)
            light.line(
                landX + (y - landY) * slant, y, landX + (high - landY) * slant, high,
                0.0014f + 0.0016f * near, tint, strength * 1.5f, 0f, trail = 0.12f,
            )
        } else {
            val age = (phase - FALLING) / (1f - FALLING)
            ripple(light, landX, landY, 0.015f + (0.05f + 0.1f * near) * age, tint, 1.3f * strength * (1f - age) * (1f - age))
            if (age < 0.25f) splash(light, landX, landY, near, age * 4f, tint, strength)
        }
    }
}

/** 1 滴ごとに違う、0〜1 の値。同じ滴なら、いつ描いても同じになる。 */
private fun random(drop: Int, turn: Float, kind: Float) =
    (sin(drop * 12.9898 + turn.mod(997f) * 78.233 + kind) * 43758.5453).mod(1.0).toFloat()

private fun ripple(light: Light, x: Float, y: Float, radius: Float, tint: Tint, strength: Float) {
    var beforeX = x + radius
    var beforeY = y
    for (i in 1..RIPPLE_POINTS) {
        val angle = i * 2f * PI.toFloat() / RIPPLE_POINTS
        val nowX = x + cos(angle) * radius
        val nowY = y + sin(angle) * radius * 0.3f
        light.line(beforeX, beforeY, nowX, nowY, 0.0014f, tint, strength, trail = 0.2f)
        beforeX = nowX
        beforeY = nowY
    }
}

private fun splash(light: Light, x: Float, y: Float, near: Float, age: Float, tint: Tint, strength: Float) {
    for (side in -1..1) {
        val out = side * 0.03f * near * age
        val up = 0.05f * (0.4f + near) * (age - age * age) * 4f
        light.line(x + out, y + up, x + out, y + up, 0.0024f, tint, strength * (1f - age) * 1.4f, trail = 0.1f)
    }
}

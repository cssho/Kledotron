package io.github.cssho.kledotron.show

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

// どの絵でも同じ意味になるように、共通で使う決まり。

const val TAU = (2 * PI).toFloat()

/** 粒が残る長さ(秒)。 */
fun lifeOf(stage: Stage) = 0.7f + 2.5f * stage.texture.tail

/** 線の太さの割合。明るいパッドほど太い。 */
fun thickness(stage: Stage) = 0.45f + 0.65f * stage.texture.weight

/** 音の高さを 0〜1 にする。 */
fun heightOf(strike: Strike) = ((strike.note - 45) / 48f).coerceIn(0f, 1f)

/** キックで一瞬ふくらむ強さ(0〜1)。端末の設定で動きを切っている間は、ふくらまない。 */
fun bumpOf(state: ShowState, stage: Stage): Float {
    if (!stage.isMoving) return 0f
    var bump = 0f
    state.each(Voice.KICK, stage.nanos, 0.6f) { strike, age -> bump += strike.velocity * exp(-age * 9f) }
    return bump.coerceAtMost(1f)
}

/** 環境のソース 1 つずつを、なだらかにつながる山として並べる。[values] に高さ、[stirs] に変わったばかりの勢いを入れる。 */
fun sensesInto(stage: Stage, values: FloatArray, stirs: FloatArray) {
    for (i in values.indices) {
        val place = (i + 0.5f) / values.size * stage.senses
        var value = 0f
        var stir = 0f
        for (s in 0 until stage.senses) {
            val away = (place - s - 0.5f) / 0.42f
            val share = exp(-away * away)
            value += stage.senseValues[s] * share
            stir += stage.senseStirs[s] * share
        }
        values[i] = value
        stirs[i] = stir
    }
}

/** 指の所の光。 */
fun touchLight(light: Light, stage: Stage) {
    light.dot(stage.touchX, stage.touchY, 0.013f, Tint.User, stage.touch * 1.3f)
    for (i in 0 until 3) {
        val angle = stage.flow.angle(1.5f) + i * TAU / 3
        val radius = 0.045f
        light.line(
            stage.touchX + cos(angle) * radius, stage.touchY + sin(angle) * radius,
            stage.touchX + cos(angle + 1.2f) * radius, stage.touchY + sin(angle + 1.2f) * radius,
            0.0018f, Tint.User, stage.touch * 0.7f,
        )
    }
}

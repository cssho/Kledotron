package io.github.cssho.kledotron.show

import kotlin.math.pow
import kotlin.math.sin

private const val MOST_DROPS = 64
private const val USUAL_DROPS = 26f

/** 絵のどこかに浮かんで消える 1 つの波紋。[place] と [other] は場所を決める値、[age] は進み具合で、どれも 0〜1。 */
fun interface DropDrawer {
    fun draw(place: Float, other: Float, age: Float, strength: Float)
}

/** 音色の「雨」の量だけ、波紋を不規則に出す。雨の音も拍とは関係なく鳴るので、音には合わせない。 */
fun drops(stage: Stage, drawer: DropDrawer) {
    if (stage.rain <= 0f) return
    val count = (USUAL_DROPS * stage.rain * 2f.pow(stage.rainForce * 1.3f)).coerceAtMost(MOST_DROPS.toFloat())
    for (i in 0 until MOST_DROPS) {
        // 雨足が変わる時は、端の 1 つから薄く増減する。
        val presence = (count - i).coerceIn(0f, 1f)
        if (presence == 0f) break
        val rate = 1f / (1.3f + 1.1f * scatter(i, 0.754878f))
        val start = scatter(i, 0.569840f)
        val age = (stage.flow.cycles(rate) + start).mod(1f)
        val turn = stage.flow.lapOf(rate, start)
        drawer.draw(random(i, turn, 0f), random(i, turn, 0.5f), age, presence * (1f - age) * (1f - age))
    }
}

/** 1 つごとに違う、0〜1 の値。同じ波紋なら、いつ描いても同じになる。 */
private fun random(drop: Int, turn: Float, kind: Float) =
    (sin(drop * 12.9898 + turn.mod(997f) * 78.233 + kind) * 43758.5453).mod(1.0).toFloat()

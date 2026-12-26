package io.github.cssho.kledotron.show

import io.github.cssho.kledotron.patch.Timbre
import io.github.cssho.kledotron.patch.TimbreItem
import kotlin.math.ln

/**
 * 音の質感から決まる、絵の質感。どれも 0〜1。曲名の場面は描かず、これだけで曲の違いを見せる。
 *
 * @param calm 和音の動きのゆるやかさ。パッドの立ち上がりと余韻から決まる。
 * @param weight 線の太さ。パッドの明るさから決まる。
 * @param softness 粒のにじみ。アルペジオの柔らかさから決まる。
 * @param tail 粒が残る長さ。アルペジオの長さから決まる。
 * @param linger 残像の残り方。残響の長さから決まる。
 * @param rain 盤に浮かぶ波紋の量。
 */
data class Texture(
    val calm: Float = 0.5f,
    val weight: Float = 0.5f,
    val softness: Float = 0f,
    val tail: Float = 0.5f,
    val linger: Float = 0.5f,
    val rain: Float = 0f,
)

fun textureOf(timbre: Timbre) = Texture(
    calm = place(timbre[TimbreItem.PAD_ATTACK] + timbre[TimbreItem.PAD_RELEASE], 0.7f, 4.5f),
    weight = place(timbre[TimbreItem.PAD_CUTOFF], 500f, 1200f),
    softness = timbre[TimbreItem.ARP_SOFT],
    tail = place(timbre[TimbreItem.ARP_DECAY], 0.1f, 1.2f),
    linger = place(timbre[TimbreItem.REVERB_SECONDS], 1.5f, 7.5f),
    rain = if (timbre[TimbreItem.DRUM_LEVEL] > 0f) timbre[TimbreItem.DRUM_RAIN] else 0f,
)

/** 耳で感じる違いに合わせて、比で並べた時の位置。 */
private fun place(value: Float, low: Float, high: Float) = (ln(value / low) / ln(high / low)).coerceIn(0f, 1f)

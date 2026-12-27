package io.github.cssho.kledotron.sample

import io.github.cssho.kledotron.patch.SampleShape
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

const val MAX_SAMPLE_SECONDS = 8

private const val WAV_HEADER_BYTES = 44
private const val BYTES_PER_SAMPLE = 2
private const val FULL = 32_767f

/** 1 チャンネル、16 ビットの音。 */
class Pcm(val samples: ShortArray, val rate: Int) {
    val seconds get() = samples.size / rate.toFloat()

    /** [count] 個に分けた、それぞれの中のいちばん大きい値(0〜1)。波形を描くのに使う。 */
    fun peaks(count: Int): FloatArray = FloatArray(count) { index ->
        val from = (index.toLong() * samples.size / count).toInt()
        val to = ((index + 1L) * samples.size / count).toInt()
        var most = 0
        for (i in from until to) most = maxOf(most, abs(samples[i].toInt()))
        (most / FULL).coerceAtMost(1f)
    }

    /** [start] フレーム目から、入れられる長さだけを切り出す。 */
    fun cut(start: Int): Pcm {
        val from = start.coerceIn(0, samples.size)
        return Pcm(samples.copyOfRange(from, min(from.toLong() + MAX_SAMPLE_SECONDS * rate, samples.size.toLong()).toInt()), rate)
    }

    fun toWav(): ByteArray {
        val bytes = samples.size * BYTES_PER_SAMPLE
        val out = ByteBuffer.allocate(WAV_HEADER_BYTES + bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".encodeToByteArray()).putInt(WAV_HEADER_BYTES - 8 + bytes).put("WAVEfmt ".encodeToByteArray())
        out.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * BYTES_PER_SAMPLE)
        out.putShort(BYTES_PER_SAMPLE.toShort()).putShort(16)
        out.put("data".encodeToByteArray()).putInt(bytes)
        out.asShortBuffer().put(samples)
        return out.array()
    }

    companion object {
        /** [toWav] で書いたものを読む。壊れていれば null。 */
        fun fromWav(bytes: ByteArray): Pcm? {
            if (bytes.size < WAV_HEADER_BYTES || bytes.decodeToString(0, 4) != "RIFF") return null
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rate = data.getInt(24)
            if (rate <= 0) return null
            data.position(WAV_HEADER_BYTES)
            return Pcm(ShortArray((bytes.size - WAV_HEADER_BYTES) / BYTES_PER_SAMPLE).also { data.asShortBuffer().get(it) }, rate)
        }
    }
}

/** 音量をそろえた音と、前後の無音を除いた範囲(0〜1)。 */
class Shaped(val pcm: Pcm, val shape: SampleShape)

/** これより小さければ、何も入っていないとみなす(0〜1)。 */
private const val LEAST_PEAK = 0.002f
private const val MOST_GAIN = 60f
private const val TARGET_LOUDNESS = 0.22f
private const val TARGET_PEAK = 0.95f
private const val WINDOW_SECONDS = 0.05f

/** いちばん大きい所に比べて、これより小さい前後は無音とみなす。 */
private const val SILENCE_RATIO = 0.04f
private const val EDGE_WINDOW_SECONDS = 0.005f

/** 出だしと余韻を削りすぎないように、前後に残す長さ。 */
private const val LEAD_SECONDS = 0.01f
private const val TAIL_SECONDS = 0.12f

/** 録った音やファイルの音を、大きさをそろえて使えるようにする。無音しかなければ null。 */
fun shape(source: Pcm): Shaped? {
    val rate = source.rate
    if (source.samples.isEmpty()) return null
    val offset = source.samples.sumOf { it.toLong() }.toFloat() / source.samples.size
    val centered = FloatArray(source.samples.size) { (source.samples[it] - offset) / FULL }
    val peak = centered.maxOf { abs(it) }
    if (peak < LEAST_PEAK) return null

    val edge = (EDGE_WINDOW_SECONDS * rate).toInt().coerceAtLeast(1)
    val heard = centered.indices.step(edge).filter { from ->
        (from until min(from + edge, centered.size)).any { abs(centered[it]) > peak * SILENCE_RATIO }
    }
    val first = (heard.first() - LEAD_SECONDS * rate) / centered.size
    val last = (heard.last() + edge + TAIL_SECONDS * rate) / centered.size

    val window = (WINDOW_SECONDS * rate).toInt().coerceAtLeast(1)
    val loudest = centered.asSequence().chunked(window).maxOf { part -> sqrt(part.sumOf { (it * it).toDouble() } / part.size) }
    val gain = minOf(TARGET_LOUDNESS / loudest.toFloat(), TARGET_PEAK / peak, MOST_GAIN)
    val samples = ShortArray(centered.size) { (centered[it] * gain * FULL).toInt().toShort() }
    // 画面のスライダーと同じ細かさにそろえる。
    fun Float.rounded() = (coerceIn(0f, 1f) * 1000).toInt() / 1000f
    val root = pitchOf(centered, rate)?.let { (it * 100).roundToInt() / 100f }
    return Shaped(Pcm(samples, rate), SampleShape(first.rounded(), (last + 0.001f).rounded(), root))
}

private const val LOWEST_HZ = 65f
private const val HIGHEST_HZ = 1_200f
private const val PITCH_WINDOW_SECONDS = 0.04f

/** 前の周期との違いがこれより小さければ、高さのある音とみなす。 */
private const val MOST_DIFFERENCE = 0.2f

/** 高さを調べる所の数。真ん中の値を使うので、出だしや語尾が外れても影響しない。 */
private const val PITCH_POINTS = 24
private const val LEAST_AGREEING = 4

/** 音の高さ(MIDI ノート番号)。手拍子や雑音のように、決まった高さがなければ null。 */
internal fun pitchOf(samples: FloatArray, rate: Int): Float? {
    // 計算を減らすために、必要な高さの範囲だけを残して間引く。
    val group = (rate / 12_000).coerceAtLeast(1)
    val thin = FloatArray(samples.size / group) { i -> (0 until group).sumOf { samples[i * group + it].toDouble() }.toFloat() / group }
    val thinRate = rate / group.toFloat()
    val window = (PITCH_WINDOW_SECONDS * thinRate).toInt()
    val most = (thinRate / LOWEST_HZ).toInt()
    val room = thin.size - window - most - 1
    if (room <= 0) return null
    val points = (0 until PITCH_POINTS).map { room * it / PITCH_POINTS }
    val sizes = points.map { at -> (at until at + window).sumOf { (thin[it] * thin[it]).toDouble() } }
    val loud = sizes.max() * 0.1
    val notes = points.zip(sizes).filter { it.second >= loud && it.second > 0 }.mapNotNull { (at, _) -> noteAt(thin, at, window, most, thinRate) }
    if (notes.size < LEAST_AGREEING) return null
    val middle = notes.sorted()[notes.size / 2]
    return middle.takeIf { notes.count { abs(it - middle) < 1f } >= maxOf(LEAST_AGREEING, notes.size / 2) }
}

/** [at] からの周期を、ずらして重ねた時の違いが小さくなる所から求める(YIN 法)。 */
private fun noteAt(samples: FloatArray, at: Int, window: Int, most: Int, rate: Float): Float? {
    val difference = FloatArray(most + 1)
    var sum = 0f
    difference[0] = 1f
    for (lag in 1..most) {
        var total = 0f
        for (i in at until at + window) {
            val gap = samples[i] - samples[i + lag]
            total += gap * gap
        }
        sum += total
        difference[lag] = if (sum > 0f) total * lag / sum else 1f
    }
    val least = (rate / HIGHEST_HZ).toInt().coerceAtLeast(2)
    var lag = (least until most).firstOrNull { difference[it] < MOST_DIFFERENCE } ?: return null
    while (lag + 1 < most && difference[lag + 1] < difference[lag]) lag++
    val (before, now, after) = Triple(difference[lag - 1], difference[lag], difference[lag + 1])
    val bend = before - 2 * now + after
    val exact = lag + if (bend > 0f) (before - after) / (2 * bend) else 0f
    return 69f + 12f * log2(rate / exact / 440f)
}

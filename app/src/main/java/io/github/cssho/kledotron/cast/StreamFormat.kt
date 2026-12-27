package io.github.cssho.kledotron.cast

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val CHANNELS = 2
private const val ADTS_HEADER = 7
private val ADTS_RATES = listOf(96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000)

/** 送る音の形式。どちらにするかは、実機で遅れと途切れを比べて決める。 */
enum class StreamFormat(val contentType: String, val extension: String) {
    WAV("audio/wav", "wav"),
    AAC("audio/aac", "aac"),
}

/** 終わりの決まっていない WAV の、頭の部分。長さには、入る最大の値を書く。 */
fun wavOpening(rate: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()).putInt(-1).put("WAVEfmt ".toByteArray()).putInt(16)
    putShort(1).putShort(CHANNELS.toShort()).putInt(rate).putInt(rate * CHANNELS * 2)
    putShort((CHANNELS * 2).toShort()).putShort(16)
    put("data".toByteArray()).putInt(-1)
}.array()

fun pcmBytes(stereo: ShortArray, frames: Int): ByteArray =
    ByteBuffer.allocate(frames * CHANNELS * 2).order(ByteOrder.LITTLE_ENDIAN)
        .apply { asShortBuffer().put(stereo, 0, frames * CHANNELS) }.array()

/** 圧縮した 1 まとまり(AAC-LC)に、途中からでも読めるように、形式を書いた部分を付ける。 */
fun adtsFrame(rate: Int, aac: ByteArray): ByteArray {
    val rateIndex = ADTS_RATES.indexOf(rate)
    require(rateIndex >= 0) { "AAC does not support $rate Hz" }
    val size = aac.size + ADTS_HEADER
    val header = intArrayOf(
        0xFF,
        0xF1,
        1 shl 6 or (rateIndex shl 2) or (CHANNELS shr 2),
        CHANNELS and 3 shl 6 or (size shr 11),
        size shr 3 and 0xFF,
        size and 7 shl 5 or 0x1F,
        0xFC,
    )
    return ByteArray(size) { if (it < ADTS_HEADER) header[it].toByte() else aac[it - ADTS_HEADER] }
}

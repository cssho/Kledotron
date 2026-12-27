package io.github.cssho.kledotron.cast

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val CHANNELS = 2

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

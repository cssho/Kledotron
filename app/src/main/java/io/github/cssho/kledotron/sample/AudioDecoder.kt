package io.github.cssho.kledotron.sample

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 長いファイルは、頭からこの長さまでを読む。 */
const val MAX_FILE_SECONDS = 5 * 60
private const val MOST_RATE = 48_000
private const val WAIT_MICROS = 10_000L

/** 何も出てこないまま待つ回数の上限。壊れたファイルで止まらないようにする。 */
private const val MOST_IDLE = 500

/**
 * 音声ファイルを読み、1 チャンネルに混ぜる。画面のスレッドでは呼ばない。
 *
 * @throws IOException 読めない、または音が入っていない時。
 */
fun decodeAudio(context: Context, uri: Uri): Pcm {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IOException("no audio track")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        codec = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        codec.configure(format, null, null, 0)
        codec.start()
        return drain(extractor, codec, format)
    } catch (error: RuntimeException) {
        // 壊れたファイルでは、MediaCodec などが IllegalStateException や IllegalArgumentException を投げる。
        throw IOException(error)
    } finally {
        codec?.release()
        extractor.release()
    }
}

private fun drain(extractor: MediaExtractor, codec: MediaCodec, input: MediaFormat): Pcm {
    val info = MediaCodec.BufferInfo()
    var mixer = Mixer(input)
    var isFed = false
    var idle = 0
    while (idle < MOST_IDLE) {
        if (!isFed) {
            val index = codec.dequeueInputBuffer(WAIT_MICROS)
            if (index >= 0) {
                val size = extractor.readSampleData(checkNotNull(codec.getInputBuffer(index)), 0)
                isFed = size < 0
                val flags = if (isFed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                codec.queueInputBuffer(index, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0), flags)
                extractor.advance()
            }
        }
        val index = codec.dequeueOutputBuffer(info, WAIT_MICROS)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            if (mixer.isEmpty) mixer = Mixer(codec.outputFormat)
        } else if (index >= 0) {
            val buffer = checkNotNull(codec.getOutputBuffer(index))
            buffer.position(info.offset).limit(info.offset + info.size)
            mixer.add(buffer.order(ByteOrder.nativeOrder()))
            codec.releaseOutputBuffer(index, false)
            if (mixer.isFull || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return mixer.finish()
            idle = 0
        } else {
            idle++
        }
    }
    throw IOException("the decoder stalled")
}

/** 左右を混ぜ、高すぎるサンプルレートを整数分の 1 に落としながらためる。 */
private class Mixer(format: MediaFormat) {
    private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
    private val sourceRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private val isFloat = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT
    private val group = (sourceRate + MOST_RATE - 1) / MOST_RATE
    private val rate = sourceRate / group
    private var samples = ShortArray(rate * MAX_SAMPLE_SECONDS)
    private var length = 0
    private var sum = 0f
    private var summed = 0

    val isEmpty get() = length == 0
    val isFull get() = length >= rate * MAX_FILE_SECONDS

    fun add(buffer: ByteBuffer) {
        val count = channels * group
        val read: () -> Float = if (isFloat) buffer::getFloat else ({ buffer.getShort() / 32_768f })
        repeat(buffer.remaining() / if (isFloat) Float.SIZE_BYTES else Short.SIZE_BYTES) {
            sum += read()
            if (++summed == count) {
                if (length == samples.size) samples = samples.copyOf(length * 2)
                samples[length++] = (sum / count * 32_767f).coerceIn(-32_768f, 32_767f).toInt().toShort()
                sum = 0f
                summed = 0
            }
        }
    }

    fun finish(): Pcm {
        if (isEmpty) throw IOException("no samples")
        return Pcm(samples.copyOf(length), rate)
    }
}

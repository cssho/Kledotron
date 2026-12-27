package io.github.cssho.kledotron.cast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.audio.SAMPLE_BLOCK
import java.io.Closeable
import java.net.InetAddress
import kotlin.concurrent.thread

private const val BIT_RATE = 192_000
private const val IDLE_SLEEP_MILLIS = 5L
/** 演奏が止まっても配信が切れないように、これだけ途切れたら無音で埋める。 */
private const val SILENCE_AFTER_NANOS = 300_000_000L
private const val NANOS_PER_SECOND = 1_000_000_000L

/** エンジンが鳴らした音を、[StreamServer] で配り続ける。 */
class CastStream(address: InetAddress, format: StreamFormat, private val rate: Int) : Closeable {
    private val server = StreamServer(
        address,
        format.contentType,
        format.extension,
        if (format == StreamFormat.WAV) wavOpening(rate) else ByteArray(0),
    )
    private val encoder = if (format == StreamFormat.AAC) AacEncoder(rate) else null
    val url get() = server.url
    val listenerCount get() = server.listenerCount

    @Volatile
    private var isOpen = true

    /** 最初に受け取り始めた時から、送った長さ。テレビ側の位置との差が、遅れになる。 */
    @Volatile
    var sentSeconds = 0.0
        private set

    private val worker = thread(name = "cast-stream") {
        try {
            run()
        } catch (error: Exception) {
            Log.w("Kledotron", "casting stopped", error)
        } finally {
            NativeEngine.setCasting(false)
            encoder?.close()
            server.close()
        }
    }

    override fun close() {
        isOpen = false
        worker.join()
    }

    private fun run() {
        val stereo = ShortArray(SAMPLE_BLOCK * 2)
        // 前回の残りを捨ててから始める。
        do { val left = NativeEngine.takeCastSamples(stereo) } while (left > 0)
        NativeEngine.setCasting(true)
        var lastSound = System.nanoTime()
        while (isOpen) {
            val frames = NativeEngine.takeCastSamples(stereo)
            val now = System.nanoTime()
            if (frames > 0) {
                lastSound = now
                send(stereo, frames)
            } else if (now - lastSound > SILENCE_AFTER_NANOS) {
                stereo.fill(0)
                send(stereo, SAMPLE_BLOCK)
                lastSound += SAMPLE_BLOCK * NANOS_PER_SECOND / rate
            } else {
                Thread.sleep(IDLE_SLEEP_MILLIS)
            }
        }
    }

    private fun send(stereo: ShortArray, frames: Int) {
        val pcm = pcmBytes(stereo, frames)
        if (encoder == null) server.send(pcm) else encoder.encode(pcm, server::send)
        if (server.listenerCount > 0) sentSeconds += frames.toDouble() / rate
    }
}

/** 音を AAC に圧縮し、1 まとまりごとに頭を付けて渡す。 */
private class AacEncoder(private val rate: Int) : Closeable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }
    private val info = MediaCodec.BufferInfo()
    private var fed = 0L

    fun encode(pcm: ByteArray, onFrame: (ByteArray) -> Unit) {
        var offset = 0
        while (offset < pcm.size) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                val input = checkNotNull(codec.getInputBuffer(index))
                val size = minOf(input.remaining(), pcm.size - offset)
                input.put(pcm, offset, size)
                codec.queueInputBuffer(index, 0, size, fed / 4 * 1_000_000 / rate, 0)
                offset += size
                fed += size
            }
            collect(onFrame)
        }
    }

    private fun collect(onFrame: (ByteArray) -> Unit) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) return
            // 形式の情報は、まとまりごとの頭に書くので送らない。
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                val aac = ByteArray(info.size)
                checkNotNull(codec.getOutputBuffer(index)).apply { position(info.offset) }.get(aac)
                onFrame(adtsFrame(rate, aac))
            }
            codec.releaseOutputBuffer(index, false)
        }
    }

    override fun close() = codec.release()
}

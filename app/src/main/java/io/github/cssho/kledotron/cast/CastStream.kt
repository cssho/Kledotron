package io.github.cssho.kledotron.cast

import android.util.Log
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.audio.SAMPLE_BLOCK
import java.io.Closeable
import java.net.InetAddress
import kotlin.concurrent.thread

/** 圧縮しない。AAC では、鳴るまでの遅れが 2 倍近くになった(Nest Hub Max で 3.7 秒と 7 秒)。 */
const val CONTENT_TYPE = "audio/wav"
/** 最初にまとめて渡す無音の長さ。機器がためる分を先に埋めて、鳴り始めてすぐ途切れるのを防ぐ。 */
private const val LEAD_SECONDS = 2.0
private const val FRAME_BYTES = 4
private const val IDLE_SLEEP_MILLIS = 5L
/** 演奏が止まっても配信が切れないように、これだけ途切れたら無音で埋める。 */
private const val SILENCE_AFTER_NANOS = 300_000_000L
private const val NANOS_PER_SECOND = 1_000_000_000L

/** エンジンが鳴らした音を、[StreamServer] で配り続ける。 */
class CastStream(address: InetAddress, private val rate: Int, picture: ByteArray) : Closeable {
    private val server = StreamServer(
        address,
        CONTENT_TYPE,
        "wav",
        wavOpening(rate) + ByteArray((LEAD_SECONDS * rate).toInt() * FRAME_BYTES),
        picture,
    )
    val url get() = server.url
    val pictureUrl get() = server.pictureUrl
    val listenerCount get() = server.listenerCount

    @Volatile
    private var isOpen = true

    /** 最初に受け取り始めた時から、送った長さ。テレビ側の位置との差が、遅れになる。 */
    @Volatile
    var sentSeconds = LEAD_SECONDS
        private set

    private val worker = thread(name = "cast-stream") {
        try {
            run()
        } catch (error: Exception) {
            Log.w("Kledotron", "casting stopped", error)
        } finally {
            NativeEngine.setCasting(false)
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
        server.send(pcmBytes(stereo, frames))
        if (server.listenerCount > 0) sentSeconds += frames.toDouble() / rate
    }
}

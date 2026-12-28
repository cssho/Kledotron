package io.github.cssho.kledotron.sample

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioDeviceInfo
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.IOException
import kotlin.concurrent.thread

private const val RATE = 48_000
private const val BLOCK = 960

/** 録り始めるまでに数える秒数。演奏の残響も、この間に消える。 */
const val COUNTDOWN_SECONDS = 3

/** 数えてから、マイクで 1 回録る。どの関数も、録音用のスレッドから呼ぶ。 */
class SampleRecorder(
    /** 使うマイク。null なら、Android に任せる。 */
    private val microphone: AudioDeviceInfo?,
    /** 録り始めるまでの、残りの秒数。 */
    private val onCount: (left: Int) -> Unit,
    /** 録った長さ(秒)。 */
    private val onStep: (seconds: Float) -> Unit,
    /** 録れなければ null。 */
    private val onDone: (Pcm?) -> Unit,
) {
    @Volatile private var isStopped = false

    fun start() {
        thread(name = "sample-recorder") { onDone(record()) }
    }

    fun stop() {
        isStopped = true
    }

    // 許可は、始める前に画面が確かめる。取り消されていれば SecurityException になる。
    @SuppressLint("MissingPermission")
    private fun record(): Pcm? {
        var recorder: AudioRecord? = null
        return try {
            val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            // 声を聞きやすくする加工の少ない入力を使う。
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(least, BLOCK * 8),
            )
            recorder.preferredDevice = microphone
            recorder.startRecording()
            countDown(recorder)
            read(recorder)
        } catch (_: RuntimeException) {
            null
        } catch (_: IOException) {
            null
        } finally {
            recorder?.release()
        }
    }

    /** マイクは開くのに時間がかかる。先に開き、数える間の音は捨てて、0 になった所からすぐ録る。 */
    private fun countDown(recorder: AudioRecord) {
        val dropped = ShortArray(BLOCK)
        var left = RATE * COUNTDOWN_SECONDS
        while (!isStopped && left > 0) {
            onCount((left + RATE - 1) / RATE)
            val count = recorder.read(dropped, 0, minOf(BLOCK, left))
            if (count <= 0) throw IOException("microphone error $count")
            left -= count
        }
    }

    private fun read(recorder: AudioRecord): Pcm {
        val samples = ShortArray(RATE * MAX_SAMPLE_SECONDS)
        var length = 0
        while (!isStopped && length < samples.size) {
            val count = recorder.read(samples, length, minOf(BLOCK, samples.size - length))
            if (count <= 0) throw IOException("microphone error $count")
            length += count
            onStep(length / RATE.toFloat())
        }
        return Pcm(samples.copyOf(length), RATE)
    }
}

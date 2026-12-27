package io.github.cssho.kledotron.sample

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.math.abs

private const val RATE = 48_000
private const val BLOCK = 960

/** 演奏の残響が消えるまで待つ長さ。 */
private const val QUIET_MILLIS = 600L

/** マイクから 1 回録る。[onStep] と [onDone] は、録音用のスレッドから呼ぶ。 */
class SampleRecorder(
    /** 録った長さ(秒)と、今の大きさ(0〜1)。 */
    private val onStep: (seconds: Float, level: Float) -> Unit,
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
        Thread.sleep(QUIET_MILLIS)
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
            recorder.startRecording()
            read(recorder)
        } catch (_: RuntimeException) {
            null
        } catch (_: IOException) {
            null
        } finally {
            recorder?.release()
        }
    }

    private fun read(recorder: AudioRecord): Pcm {
        val samples = ShortArray(RATE * MAX_SAMPLE_SECONDS)
        var length = 0
        while (!isStopped && length < samples.size) {
            val count = recorder.read(samples, length, minOf(BLOCK, samples.size - length))
            if (count <= 0) throw IOException("microphone error $count")
            var most = 0
            for (i in length until length + count) most = maxOf(most, abs(samples[i].toInt()))
            length += count
            onStep(length / RATE.toFloat(), most / 32_768f)
        }
        return Pcm(samples.copyOf(length), RATE)
    }
}

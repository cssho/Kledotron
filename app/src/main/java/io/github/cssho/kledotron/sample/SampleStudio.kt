package io.github.cssho.kledotron.sample

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.audio.Microphones
import io.github.cssho.kledotron.patch.BuiltInSample
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Sample
import io.github.cssho.kledotron.play.Playback
import java.io.IOException
import java.util.concurrent.ExecutorService

private const val MOST_LABEL = 24

/** 音を録る、またはファイルから取り込んで、今のパッチに入れる。画面のスレッドで使う。 */
class SampleStudio(
    private val context: Context,
    private val store: SampleStore,
    private val worker: ExecutorService,
    private val playback: Playback,
    private val holder: PatchHolder,
    private val microphones: Microphones,
    /** 選んでいる言語の文言。 */
    private val words: () -> Context,
) {
    sealed interface Stage {
        data object Idle : Stage

        /** 録っている。始まるまでは [recordedSeconds] が 0 で、[countdown] が減っていく。 */
        data object Recording : Stage

        /** ファイルを読んでいる、または書いている。 */
        data object Working : Stage

        /** 長いファイルの、使う所を選んでいる。 */
        class Choosing(val pcm: Pcm, val peaks: FloatArray, internal val slot: Int, internal val label: String) : Stage

        /** アプリに入っている音を選んでいる。 */
        data class Browsing(internal val slot: Int, val picked: BuiltInSample? = null) : Stage
    }

    var stage by mutableStateOf<Stage>(Stage.Idle)
        private set
    var recordedSeconds by mutableFloatStateOf(0f)
        private set

    /** 録り始めるまでの、残りの秒数。 */
    var countdown by mutableIntStateOf(COUNTDOWN_SECONDS)
        private set

    /** うまくいかなかった理由。 */
    @get:StringRes
    var failure by mutableStateOf<Int?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var recorder: SampleRecorder? = null
    private var preview: AudioTrack? = null

    /** 終わったら、演奏を再開するか。 */
    private var resumes = false

    fun record(slot: Int) {
        if (stage != Stage.Idle) return
        begin(Stage.Recording)
        recordedSeconds = 0f
        countdown = COUNTDOWN_SECONDS
        quiet()
        lateinit var own: SampleRecorder
        own = SampleRecorder(
            microphones.device,
            onCount = { countdown = it },
            onStep = { recordedSeconds = it },
            onDone = { pcm ->
                main.post {
                    // やめた録音の後から届いた分は捨てる。
                    if (recorder === own) {
                        recorder = null
                        resume()
                        place(slot, pcm, null, R.string.sample_record_failed)
                    }
                }
            },
        )
        recorder = own
        own.start()
    }

    /** 録り終えて、パッチに入れる。 */
    fun finishRecording() {
        recorder?.stop()
    }

    fun importFile(slot: Int, uri: Uri) {
        if (stage != Stage.Idle) return
        begin(Stage.Working)
        worker.execute {
            val label = labelOf(uri)
            val pcm = try {
                decodeAudio(context, uri)
            } catch (_: IOException) {
                null
            }
            val peaks = pcm?.takeIf { it.seconds > MAX_SAMPLE_SECONDS }?.peaks(WAVE_COLUMNS)
            main.post {
                if (pcm != null && peaks != null) {
                    stage = Stage.Choosing(pcm, peaks, slot, label)
                } else {
                    place(slot, pcm, label, R.string.sample_import_failed)
                }
            }
        }
    }

    /** 選んでいる所を鳴らす。演奏は止める。 */
    fun listenTo(start: Int) {
        val choosing = stage as? Stage.Choosing ?: return
        preview(choosing.pcm.cut(start))
    }

    fun browse(slot: Int) {
        if (stage == Stage.Idle) begin(Stage.Browsing(slot))
    }

    /** 選んで、鳴らしてみる。 */
    fun pick(sample: BuiltInSample) {
        val picked = (stage as? Stage.Browsing ?: return).copy(picked = sample)
        stage = picked
        worker.execute {
            val pcm = store.read(sample.file)
            // 読んでいる間に、閉じたり別の音を選んだりしたら鳴らさない。
            main.post { if (pcm != null && stage === picked) preview(pcm) }
        }
    }

    fun usePicked() {
        val browsing = stage as? Stage.Browsing ?: return
        val sample = browsing.picked ?: return
        stopPreview()
        stage = Stage.Idle
        holder.setSample(browsing.slot, sample)
        resume()
    }

    private fun preview(part: Pcm) {
        quiet()
        stopPreview()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(part.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        preview = AudioTrack.Builder().setAudioFormat(format).setAudioAttributes(attributes)
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(part.samples.size * Short.SIZE_BYTES).build()
            .also {
                it.write(part.samples, 0, part.samples.size)
                it.play()
            }
    }

    fun choose(start: Int) {
        val choosing = stage as? Stage.Choosing ?: return
        stopPreview()
        resume()
        place(choosing.slot, choosing.pcm.cut(start), choosing.label, R.string.sample_import_failed)
    }

    /** 録音や、使う所の選択をやめる。 */
    fun cancel() {
        if (stage == Stage.Working) return
        recorder?.stop()
        recorder = null
        stopPreview()
        stage = Stage.Idle
        resume()
    }

    /** 画面を離れる。離れた後は録れないので、そこまでを使う。数えている間なら、やめる。 */
    fun leave() {
        stopPreview()
        if (recorder != null && recordedSeconds == 0f) return cancel()
        if (recorder != null) finishRecording()
        resume()
    }

    fun remove(slot: Int) {
        failure = null
        holder.removeSample(slot)
    }

    private fun begin(next: Stage) {
        failure = null
        stage = next
    }

    private fun quiet() {
        if (!playback.isPlaying) return
        resumes = true
        playback.stop()
    }

    private fun resume() {
        if (resumes) playback.play()
        resumes = false
    }

    private fun place(slot: Int, pcm: Pcm?, label: String?, @StringRes failed: Int) {
        stage = Stage.Working
        worker.execute {
            val shaped = pcm?.let(::shape)
            val name = shaped?.let { store.add(it.pcm) }
            main.post {
                stage = Stage.Idle
                if (shaped == null || name == null) {
                    failure = if (pcm != null && shaped == null) R.string.sample_silent else failed
                } else {
                    val sample = Sample(name, label ?: words().getString(R.string.sample_recorded))
                    holder.setSample(slot, sample, shaped.shape)
                }
            }
        }
    }

    private fun stopPreview() {
        preview?.release()
        preview = null
    }

    private fun labelOf(uri: Uri): String {
        val name = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: RuntimeException) {
            // 相手のアプリの作りによって、いろいろな例外が来る。名前がなくても取り込める。
            null
        }
        return name?.substringBeforeLast('.')?.take(MOST_LABEL)?.ifBlank { null } ?: words().getString(R.string.sample_file)
    }

    companion object {
        /** 波形を描く時の、横の細かさ。 */
        const val WAVE_COLUMNS = 240
    }
}

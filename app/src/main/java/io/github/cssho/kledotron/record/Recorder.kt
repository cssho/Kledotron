package io.github.cssho.kledotron.record

import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.audio.SAMPLE_BLOCK
import java.nio.ByteBuffer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

private const val CHANNELS = 2
private const val AUDIO_BIT_RATE = 192_000
private const val VIDEO_BITS_PER_PIXEL = 0.1f
/** AAC の圧縮が先頭に足す無音の長さ。MP4 に記録されないので、その分だけ先の音から入れて、絵とそろえる。 */
private const val AAC_DELAY_FRAMES = 2048
private const val USUAL_SAMPLE_RATE = 48_000
private const val IDLE_MILLIS = 5L
private const val WAIT_MICROS = 10_000L
/** これより短い録画は残さない。 */
private const val SHORTEST_NANOS = 1_000_000_000L
/** 仕上げが進まなくなったとみなす時間。 */
private const val FINISH_LIMIT_NANOS = 8_000_000_000L

/** 録画の大きさと細かさ。 */
data class VideoSize(val width: Int, val height: Int, val framesPerSecond: Int)

/**
 * アプリの中の音と、[surface] に描かれた絵を、1 つの MP4 にする。[video] がなければ、音だけの M4A にする。
 *
 * 音と絵の時刻は、どちらも System.nanoTime で受け取り、[startNanos] を 0 秒とする。
 *
 * @param endNanos この時刻で止める。途中で早めてもよい。
 * @param onFinish 結果を受け取る。録画用のスレッドから呼ぶ。
 */
class Recorder(
    context: Context,
    private val video: VideoSize?,
    val startNanos: Long,
    @Volatile var endNanos: Long,
    private val onFinish: (Result) -> Unit,
) {
    sealed interface Result {
        data class Saved(val file: Uri) : Result

        /** 短すぎるので、残さなかった。 */
        data object TooShort : Result

        data object Failed : Result
    }

    private val resolver = context.applicationContext.contentResolver
    private val rate = NativeEngine.sampleRate().takeIf { it > 0 } ?: USUAL_SAMPLE_RATE
    private val timeline = AudioTimeline(startNanos + AAC_DELAY_FRAMES * 1_000_000_000L / rate, rate)

    private val videoTrack = video?.let { Encoded(videoFormat(it)) }
    private val audioTrack = Encoded(audioFormat())
    private val tracks = listOfNotNull(videoTrack, audioTrack)

    /** 絵を描き込む場所。音だけの時はない。 */
    val surface: Surface? = videoTrack?.codec?.createInputSurface()

    @Volatile
    private var isFinishing = false

    /** 書き込みが終わったか。失敗した時は、[finish] を待たずに終わる。 */
    @Volatile
    var isOver = false
        private set

    fun start() {
        thread(name = "record") { run() }
    }

    /** 今までの分で終える。[surface] には、もう描いてはいけない。 */
    fun finish() {
        endNanos = minOf(endNanos, System.nanoTime())
        isFinishing = true
    }

    private fun run() {
        var isSaved = false
        val file = createFile()
        try {
            if (file != null) {
                resolver.openFileDescriptor(file, "rw")?.use { write(it) }
                isSaved = true
            }
        } catch (error: Exception) {
            // コーデックの失敗や空き容量の不足。録画だけをあきらめ、演奏は続ける。
            Log.w("Kledotron", "recording failed", error)
        } finally {
            isOver = true
            NativeEngine.setRecording(false)
            for (track in tracks) track.release()
            surface?.release()
        }
        val isTooShort = endNanos - startNanos < SHORTEST_NANOS
        if (file != null) {
            if (isSaved && !isTooShort) publish(file) else resolver.delete(file, null, null)
        }
        onFinish(
            when {
                isTooShort -> Result.TooShort
                file != null && isSaved -> Result.Saved(file)
                else -> Result.Failed
            },
        )
    }

    private fun write(file: ParcelFileDescriptor) {
        val muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            for (track in tracks) track.codec.start()
            startAudio()
            var hasFinished = false
            var deadline = Long.MAX_VALUE
            var isWriting = false
            while (tracks.any { !it.isOver }) {
                feedAudio()
                if (isFinishing && !hasFinished) {
                    videoTrack?.codec?.signalEndOfInputStream()
                    hasFinished = true
                    deadline = System.nanoTime() + FINISH_LIMIT_NANOS
                }
                for (track in tracks) track.collect()
                if (!isWriting && tracks.all { it.format != null }) {
                    for (track in tracks) track.index = muxer.addTrack(checkNotNull(track.format))
                    muxer.start()
                    isWriting = true
                }
                if (isWriting) for (track in tracks) track.writeTo(muxer)
                check(System.nanoTime() < deadline) { "the encoder did not finish" }
                Thread.sleep(IDLE_MILLIS)
            }
            muxer.stop()
            Log.i("Kledotron", "recorded ${timeline.frames * 1000 / rate} ms, lost ${NativeEngine.takeLostSamples()} samples")
        } finally {
            muxer.release()
        }
    }

    private val block = ShortArray(SAMPLE_BLOCK * CHANNELS)
    private val silence = ShortArray(SAMPLE_BLOCK * CHANNELS)
    private val time = LongArray(1)
    private var hasEndedAudio = false

    private fun startAudio() {
        while (NativeEngine.takeSamples(block, time) > 0) { // 前の録画の残りを読み捨てる。
        }
        NativeEngine.takeLostSamples()
        NativeEngine.setRecording(true)
    }

    private fun feedAudio() {
        if (hasEndedAudio) return
        while (true) {
            val frames = NativeEngine.takeSamples(block, time)
            if (frames == 0) break
            val part = timeline.place(time[0], frames, endNanos)
            writeSilence(part.silence)
            writeAudio(block, part.from, part.count)
        }
        writeSilence(timeline.missingAt(System.nanoTime(), endNanos))
        if (timeline.isOver(endNanos)) {
            hasEndedAudio = true
            putAudio(block, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun writeSilence(frames: Int) {
        var left = frames
        while (left > 0) {
            val count = minOf(left, SAMPLE_BLOCK)
            writeAudio(silence, 0, count)
            left -= count
        }
    }

    private fun writeAudio(samples: ShortArray, from: Int, count: Int) {
        if (count > 0) putAudio(samples, from, count, 0)
    }

    private fun putAudio(samples: ShortArray, from: Int, count: Int, flags: Int) {
        val codec = audioTrack.codec
        val deadline = System.nanoTime() + FINISH_LIMIT_NANOS
        var index = codec.dequeueInputBuffer(WAIT_MICROS)
        while (index < 0) {
            // 出口が詰まっていると、入り口も空かない。
            audioTrack.collect()
            check(System.nanoTime() < deadline) { "the audio encoder is stuck" }
            index = codec.dequeueInputBuffer(WAIT_MICROS)
        }
        val bytes = count * CHANNELS * Short.SIZE_BYTES
        checkNotNull(codec.getInputBuffer(index)).asShortBuffer().put(samples, from * CHANNELS, count * CHANNELS)
        codec.queueInputBuffer(index, 0, bytes, timeline.frames * 1_000_000L / rate, flags)
        timeline.frames += count
    }

    private fun createFile(): Uri? {
        val name = "KLEDOTRON_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, if (video != null) "$name.mp4" else "$name.m4a")
            put(MediaStore.MediaColumns.MIME_TYPE, if (video != null) "video/mp4" else "audio/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (video != null) "Movies/KLEDOTRON" else "Music/KLEDOTRON")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val files = if (video != null) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Audio.Media.getContentUri(volume)
        return try {
            resolver.insert(files, values)
        } catch (error: RuntimeException) {
            Log.w("Kledotron", "no place to record", error)
            null
        }
    }

    private fun publish(file: Uri) {
        resolver.update(file, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    private fun videoFormat(video: VideoSize) =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, video.width, video.height).apply {
            val pixels = video.width * video.height * video.framesPerSecond
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (pixels * VIDEO_BITS_PER_PIXEL).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, video.framesPerSecond)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }

    private fun audioFormat() =
        MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_CHANNEL_MASK, AudioFormat.CHANNEL_IN_STEREO)
            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, SAMPLE_BLOCK * CHANNELS * Short.SIZE_BYTES)
        }
}

/** 片方の圧縮の、出てきたデータを順に受け取る。もう片方の準備ができるまでは、ためておく。 */
private class Encoded(wanted: MediaFormat) {
    val codec: MediaCodec = MediaCodec.createEncoderByType(checkNotNull(wanted.getString(MediaFormat.KEY_MIME)))
    var format: MediaFormat? = null
        private set
    var index = -1
    var isOver = false
        private set

    private val info = MediaCodec.BufferInfo()
    private val waiting = ArrayDeque<Pair<ByteBuffer, MediaCodec.BufferInfo>>()
    private var hasEnded = false

    init {
        codec.configure(wanted, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    }

    fun collect() {
        while (!hasEnded) {
            val at = codec.dequeueOutputBuffer(info, 0)
            if (at == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                format = codec.outputFormat
                continue
            }
            if (at < 0) return
            // 設定のデータは format に入っているので、書かない。
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val source = checkNotNull(codec.getOutputBuffer(at))
                source.position(info.offset).limit(info.offset + info.size)
                val copy = ByteBuffer.allocateDirect(info.size).put(source)
                copy.flip()
                waiting += copy to MediaCodec.BufferInfo().also { it.set(0, info.size, info.presentationTimeUs, info.flags) }
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) hasEnded = true
            codec.releaseOutputBuffer(at, false)
        }
    }

    fun writeTo(muxer: MediaMuxer) {
        while (waiting.isNotEmpty()) {
            val (data, about) = waiting.removeFirst()
            muxer.writeSampleData(index, data, about)
        }
        isOver = hasEnded
    }

    fun release() = codec.release()
}

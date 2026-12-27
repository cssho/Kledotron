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
import kotlin.math.roundToLong

private const val CHANNELS = 2
private const val AUDIO_BIT_RATE = 192_000
private const val VIDEO_BITS_PER_PIXEL = 0.1f
/** AAC の圧縮が先頭に足す無音の長さ。MP4 に記録されないので、その分だけ先の音から入れて、絵とそろえる。 */
private const val AAC_DELAY_FRAMES = 2048
/** AAC の 1 つのまとまりの長さ。 */
private const val AAC_BLOCK_FRAMES = 1024
/** 終わりを、始まりの直前の音へ溶かす長さ。 */
private const val JOINT_SECONDS = 0.05
/** 終わりとの差がこれより小さければ、途中で止めたのではないとみなす。 */
private const val END_TOLERANCE_NANOS = 150_000_000L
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
 * @param loops くり返し再生した時に、終わりと始まりがつながるようにする。
 * @param onFinish 結果を受け取る。録画用のスレッドから呼ぶ。
 */
class Recorder(
    context: Context,
    private val video: VideoSize?,
    val startNanos: Long,
    @Volatile var endNanos: Long,
    val loops: Boolean,
    private val onFinish: (Result) -> Unit,
) {
    companion object {
        /** 音の受け渡しは 1 つしかないので、同時には録れない。 */
        @Volatile
        var isBusy = false
            private set
    }

    sealed interface Result {
        data class Saved(val file: Uri) : Result

        /** 短すぎるので、残さなかった。 */
        data object TooShort : Result

        data object Failed : Result
    }

    private val resolver = context.applicationContext.contentResolver
    private val rate = NativeEngine.sampleRate().takeIf { it > 0 } ?: USUAL_SAMPLE_RATE
    private val jointFrames = (JOINT_SECONDS * rate).toInt()
    private val joint = if (loops) LoopJoint(jointFrames, AAC_DELAY_FRAMES + AAC_BLOCK_FRAMES, AAC_BLOCK_FRAMES, CHANNELS) else null

    /** つなげる時は、始まりの少し前の音から受け取る。 */
    private val soundStart = startNanos + (if (loops) -jointFrames else AAC_DELAY_FRAMES) * 1_000_000_000L / rate
    private val timeline = AudioTimeline(soundStart, rate)

    /** 圧縮に渡したフレーム数。 */
    private var fed = 0L

    private val videoTrack = video?.let { Encoded(videoFormat(it)) }
    private val audioTrack = Encoded(audioFormat(), if (loops) AAC_DELAY_FRAMES / AAC_BLOCK_FRAMES else 0, AAC_BLOCK_FRAMES * 1_000_000L / rate)
    private val tracks = listOfNotNull(videoTrack, audioTrack)

    /** 絵を描き込む場所。音だけの時はない。 */
    val surface: Surface? = videoTrack?.codec?.createInputSurface()

    @Volatile
    private var isFinishing = false

    /** 途中で止めたので、終わりを始まりにつなげない。 */
    @Volatile
    private var isCut = false

    /** 書き込みが終わったか。失敗した時は、[finish] を待たずに終わる。 */
    @Volatile
    var isOver = false
        private set

    fun start() {
        isBusy = true
        thread(name = "record") { run() }
    }

    /** 今から [tailNanos] 後までの分で終える。[surface] には、もう描いてはいけない。 */
    fun finish(tailNanos: Long = 0) {
        val now = System.nanoTime() + tailNanos
        if (now < endNanos - END_TOLERANCE_NANOS) isCut = true
        if (isCut || !loops) endNanos = minOf(endNanos, now)
        isFinishing = true
    }

    private fun run() {
        var isSaved = false
        // 圧縮の準備は遅れることがあるので、先に音をため始める。
        startAudio()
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
            isBusy = false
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
            Log.i("Kledotron", "recorded ${timeline.frames * 1000 / rate} ms, lost ${NativeEngine.takeLostSamples()} samples, filled ${filled * 1000 / rate} ms")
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

    /**
     * 音の終わり。くり返す時は、圧縮のまとまりの境目に合わせる。端数があると、溶かし終わる前に切れる。
     *
     * 溶かし始める少し前に決めて、途中で動かないようにする。
     */
    private fun audioEnd(): Long {
        if (joint == null || isCut) return endNanos
        fixedEnd?.let { return it }
        val blocks = ((timeline.positionOf(endNanos) - jointFrames).toDouble() / AAC_BLOCK_FRAMES).roundToLong()
        val frames = jointFrames + blocks * AAC_BLOCK_FRAMES
        val end = timeline.nanosOf(frames)
        if (timeline.frames + jointFrames + 2 * SAMPLE_BLOCK >= frames) fixedEnd = end
        return end
    }

    private var fixedEnd: Long? = null

    private fun feedAudio() {
        if (hasEndedAudio) return
        while (true) {
            val frames = NativeEngine.takeSamples(block, time)
            if (frames == 0) break
            val part = timeline.place(time[0], frames, audioEnd())
            writeSilence(part.silence)
            writeAudio(block, part.from, part.count)
        }
        writeSilence(timeline.missingAt(System.nanoTime(), audioEnd()))
        if (timeline.isOver(audioEnd())) {
            hasEndedAudio = true
            closeLoop()
            putAudio(block, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    /** 音が届かず、無音で埋めたフレーム数。 */
    private var filled = 0L

    private fun writeSilence(frames: Int) {
        filled += frames
        var left = frames
        while (left > 0) {
            val count = minOf(left, SAMPLE_BLOCK)
            silence.fill(0)
            writeAudio(silence, 0, count)
            left -= count
        }
    }

    private fun writeAudio(samples: ShortArray, from: Int, count: Int) {
        if (count == 0) return
        val end = if (isCut) Long.MAX_VALUE else timeline.positionOf(audioEnd())
        val dropped = joint?.pass(samples, from, count, timeline.frames, end) ?: 0
        timeline.frames += count
        if (count > dropped) putAudio(samples, from + dropped, count - dropped, 0)
    }

    /** 圧縮が先頭に足す無音を捨て、絵と同じ長さで切る。無音が残ると、くり返すたびに音が途切れる。 */
    private fun closeLoop() {
        val joint = joint ?: return
        // 始まりの前の 1 つは、再生されないまとまりになる。
        audioTrack.mostBlocks = ((fed + AAC_BLOCK_FRAMES / 2) / AAC_BLOCK_FRAMES).toInt()
        val frames = joint.tail.size / CHANNELS
        for (from in 0 until frames step SAMPLE_BLOCK) putAudio(joint.tail, from, minOf(SAMPLE_BLOCK, frames - from), 0)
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
        codec.queueInputBuffer(index, 0, bytes, fed * 1_000_000L / rate, flags)
        fed += count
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
/**
 * @param dropped 先頭から捨てる、圧縮されたまとまりの数。
 *
 * 捨てた時は、残りの 1 つめを 0 より前の時刻にする。再生はされないが、次のまとまりを正しく戻すのに要る。
 */
private class Encoded(wanted: MediaFormat, private val dropped: Int = 0, private val blockMicros: Long = 0) {
    val codec: MediaCodec = MediaCodec.createEncoderByType(checkNotNull(wanted.getString(MediaFormat.KEY_MIME)))
    var format: MediaFormat? = null
        private set
    var index = -1

    /** 捨てた後に書く数の上限。 */
    var mostBlocks = Int.MAX_VALUE
    private var blocks = 0
    private var firstMicros = 0L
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
                val block = blocks++ - dropped
                if (block == 0 && dropped > 0) firstMicros = info.presentationTimeUs + blockMicros
                if (block in 0 until mostBlocks) {
                    val source = checkNotNull(codec.getOutputBuffer(at))
                    source.position(info.offset).limit(info.offset + info.size)
                    val copy = ByteBuffer.allocateDirect(info.size).put(source)
                    copy.flip()
                    val micros = info.presentationTimeUs - firstMicros
                    waiting += copy to MediaCodec.BufferInfo().also { it.set(0, info.size, micros, info.flags) }
                }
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

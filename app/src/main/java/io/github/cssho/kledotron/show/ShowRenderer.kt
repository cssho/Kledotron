package io.github.cssho.kledotron.show

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.record.Recorder
import io.github.cssho.kledotron.record.VideoSize
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Origin
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.BarClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp

private const val NOTE_BATCH = 64
private const val MOST_LINES = 6000
/** 描き始めてから、画面に出るまでのおよその時間。 */
private const val DISPLAY_DELAY_NANOS = 25_000_000L
/** 描く間隔の下限。これより細かい画面では、何回かに 1 回だけ描く。 */
private const val SHORTEST_FRAME_NANOS = 15_000_000L
/** 録画を始めるまでの、最低限の時間。先に作られる音を取りこぼさないようにする。 */
private const val RECORD_LEAD_NANOS = 400_000_000L
private const val RELEASE_WAIT_SECONDS = 2L
private const val REPORT_NANOS = 10_000_000_000L

/** 絵の大きさ。録画もこの大きさになる。 */
val ShowSize = VideoSize(1080, 1920, 60)

/** 専用のスレッドで、音に合わせた絵を画面と録画に描く。関数はどれも、画面のスレッドから呼ぶ。 */
class ShowRenderer(private val context: Context, private val sources: SourceRegistry) {
    private val worker = HandlerThread("show").apply { start() }
    private val handler = Handler(worker.looper)
    private val main = Handler(Looper.getMainLooper())

    /** 指が触れているか。 */
    @Volatile var isTouched = false
    /** 流れる動きを見せるか。 */
    @Volatile var isMoving = true
    @Volatile var colors = showColors(rgb = null, root = 0)
    /** ディレイの間隔(16 分音符の数)。 */
    @Volatile var delaySteps = 0f
    @Volatile var delayFeedback = 0f
    @Volatile var delaySend = 0f

    // 以下は、描くスレッドだけが触る。
    private var egl: ShowEgl? = null
    private var painter: ShowPainter? = null
    private var screen: EGLSurface? = null
    private var recorder: Recorder? = null
    private var recording: EGLSurface? = null
    private var lastRecorded = 0L
    private var caption: Bitmap? = null
    private var isRunning = false
    private var lastFrame = 0L

    private val state = ShowState()
    private val stage = Stage()
    private val light = Light(MOST_LINES)
    private val clock = BarClock()
    private val scene: Scene = OrbitScene()
    private val notes = LongArray(NOTE_BATCH * 2)
    private val frameCallback = Choreographer.FrameCallback(::onFrame)

    private var drawn = 0
    private var slow = 0
    private var workNanos = 0L
    private var reportAt = 0L

    /** 隅に重ねる画像。null なら何も重ねない。 */
    fun setCaption(image: Bitmap?) {
        handler.post {
            caption = image
            painter?.setCaption(image)
        }
    }

    fun attach(surface: Surface) {
        surface.setFrameRate(ShowSize.framesPerSecond.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        handler.post {
            try {
                val egl = egl ?: ShowEgl().also { egl = it }
                screen = egl.open(surface).also(egl::use)
                if (painter == null) painter = ShowPainter(ShowSize.width, ShowSize.height).also { it.setCaption(caption) }
                begin()
            } catch (error: IllegalStateException) {
                Log.w("Kledotron", "show could not start", error)
            }
        }
    }

    /** 戻った後は、画面に描かない。 */
    fun detach() = runAndWait {
        end()
        closeRecording()
        screen?.let { egl?.close(it) }
        screen = null
    }

    fun release() {
        runAndWait {
            end()
            closeRecording()
            screen?.let { egl?.close(it) }
            egl?.release()
            egl = null
        }
        worker.quitSafely()
    }

    private fun runAndWait(work: () -> Unit) {
        val done = CountDownLatch(1)
        handler.post {
            work()
            done.countDown()
        }
        done.await(RELEASE_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    /** [seconds] 秒の録画を始める。[onFinish] は画面のスレッドで呼ぶ。 */
    fun record(seconds: Float, onFinish: (Uri?) -> Unit) {
        handler.post {
            val egl = egl
            if (egl == null || recorder != null) return@post
            val start = System.nanoTime() + RECORD_LEAD_NANOS
            val end = start + (seconds * 1e9f).toLong()
            try {
                val next = Recorder(context, ShowSize, start, end) { uri -> main.post { onFinish(uri) } }
                recording = egl.open(next.surface)
                recorder = next
                lastRecorded = 0L
                next.start()
            } catch (error: Exception) {
                // 録画用のコーデックが使えない。
                Log.w("Kledotron", "recording could not start", error)
                main.post { onFinish(null) }
            }
        }
    }

    fun stopRecording() {
        handler.post { closeRecording() }
    }

    private fun closeRecording() {
        recording?.let { egl?.close(it) }
        recording = null
        recorder?.finishVideo()
        recorder = null
    }

    private fun begin() {
        if (isRunning) return
        isRunning = true
        while (NativeEngine.takeShowNotes(notes) > 0) { // 前に読み残した音は、もう古い。
        }
        NativeEngine.setShowsNotes(true)
        reportAt = System.nanoTime() + REPORT_NANOS
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun end() {
        if (!isRunning) return
        isRunning = false
        NativeEngine.setShowsNotes(false)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        report()
    }

    private fun onFrame(frameNanos: Long) {
        if (!isRunning) return
        Choreographer.getInstance().postFrameCallback(frameCallback)
        if (frameNanos - lastFrame < SHORTEST_FRAME_NANOS) return
        val seconds = ((frameNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        if (lastFrame != 0L && seconds > 1.5f / ShowSize.framesPerSecond) slow++
        lastFrame = frameNanos
        val began = System.nanoTime()
        prepare(frameNanos + DISPLAY_DELAY_NANOS, seconds)
        light.clear()
        scene.draw(light, state, stage)
        paint(seconds)
        drawn++
        workNanos += System.nanoTime() - began
        if (began > reportAt) report()
    }

    private fun prepare(nanos: Long, seconds: Float) {
        do {
            val count = NativeEngine.takeShowNotes(notes)
            for (i in 0 until count) state.onNote(notes[i * 2], notes[i * 2 + 1].toInt())
        } while (count == NOTE_BATCH)
        val pace = NativeEngine.stepsPerSecond()
        state.echo = Echo(if (pace > 0f) delaySteps / pace else 0f, delayFeedback, delaySend)
        state.advance(nanos)
        clock.advance(nanos, NativeEngine.barPosition(), pace)

        stage.nanos = nanos
        if (isMoving) stage.flow += seconds
        stage.bar = clock.position
        stage.tint = colors.main
        stage.second = colors.second
        stage.isMoving = isMoving
        val ease = 1f - exp(-seconds * 4f)
        stage.environment += (environmentLevel() - stage.environment) * ease
        val tiltEase = if (isMoving) ease else 0f
        stage.tiltSide += (tilt("tilt_side") - stage.tiltSide) * tiltEase
        stage.tiltForward += (tilt("tilt_forward") - stage.tiltForward) * tiltEase
        stage.touchX = (sources.touchX.position * 2f - 1f) * HALF_WIDTH
        stage.touchY = sources.touchY.position * 2f - 1f
        stage.touch = if (isTouched) 1f else (stage.touch - seconds * 1.5f).coerceAtLeast(0f)
    }

    private val environment = sources.metered.filter { it.origin == Origin.ENVIRONMENT }
    private val byId = sources.metered.associateBy { it.id }

    private fun tilt(id: String) = byId[id]?.contribution ?: 0f

    private fun environmentLevel(): Float {
        var sum = 0f
        var count = 0
        for (source in environment) {
            if (source.availability != Availability.ACTIVE) continue
            sum += abs(source.contribution)
            count++
        }
        return if (count == 0) 0f else sum / count
    }

    private fun paint(seconds: Float) {
        val egl = egl ?: return
        val painter = painter ?: return
        painter.paint(light, seconds, (drawn % 97).toFloat())
        recordFrame(egl, painter)
        val screen = screen ?: return
        egl.use(screen)
        painter.copyTo(egl.widthOf(screen), egl.heightOf(screen))
        egl.show(screen)
    }

    private fun recordFrame(egl: ShowEgl, painter: ShowPainter) {
        val recorder = recorder ?: return
        val target = recording ?: return
        val nanos = stage.nanos
        if (nanos >= recorder.endNanos) {
            closeRecording()
            return
        }
        if (nanos < recorder.startNanos) return
        if (nanos - lastRecorded < 900_000_000L / ShowSize.framesPerSecond) return
        lastRecorded = nanos
        egl.use(target)
        egl.setInterval(0)
        painter.copyTo(ShowSize.width, ShowSize.height)
        egl.setTime(target, nanos - recorder.startNanos)
        egl.show(target)
    }

    private fun report() {
        if (drawn > 0) {
            Log.i("Kledotron", "show frames=$drawn late=$slow work=${workNanos / drawn / 1000}us lines=${light.count}")
        }
        drawn = 0
        slow = 0
        workNanos = 0
        reportAt = System.nanoTime() + REPORT_NANOS
    }
}

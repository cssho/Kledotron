package io.github.cssho.kledotron.show

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.movementsInto
import io.github.cssho.kledotron.record.VideoSize
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Origin
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.BarClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

private const val NOTE_BATCH = 64
private const val MOST_LINES = 6000
/** 描き始めてから、画面に出るまでのおよその時間。 */
/** 録画の終わりを、最初の絵へ溶かす時間。 */
private const val JOINT_NANOS = 500_000_000L
private const val DISPLAY_DELAY_NANOS = 25_000_000L
/** 描く間隔の下限。これより細かい画面では、何回かに 1 回だけ描く。 */
private const val SHORTEST_FRAME_NANOS = 15_000_000L
/** 音の列に混ざっている、小節の中での位置の合図と、その細かさ。Rust 側の bar_message と一致させる。 */
private const val BAR_POSITION = 0xFE
private const val BAR_SCALE = 4096f
private const val RELEASE_WAIT_SECONDS = 2L
/** 環境の値が変わった時の、光の強さと消える速さ。 */
private const val STIR_GAIN = 5f
private const val STIR_FADE = 1.6f
private const val WARP_GAIN = 7f
private const val SPIN_GAIN = 5f
/** ループの録画を途中でやめた時に、センサーの効きが戻る長さ(秒)。 */
private const val SHARE_SECONDS = 0.2f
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
    /** なぞれる高さの範囲。絵の上端が 0。操作に隠れる所を除いて、見えている所の端から端までで音を動かす。 */
    @Volatile var reach = 0f..1f
    /** 流れる動きを見せるか。 */
    @Volatile var isMoving = true
    @Volatile var colors = showColors(rgb = null, root = 0)
    /** ディレイの間隔(16 分音符の数)。 */
    @Volatile var delaySteps = 0f
    @Volatile var delayFeedback = 0f
    @Volatile var delaySend = 0f
    @Volatile var texture = Texture()
    @Volatile var picture = Picture.ORBIT
    @Volatile var connections: Map<Route, Float> = emptyMap()

    /** つまみは、手で決めた値なので、ループの両端でも効かせる。 */
    private val kept = sources.macros.map { it.id }.toSet()
    val recordings = RecordingControl(context, sources.all.foldIndexed(0) { i, bits, source -> if (source.id in kept) bits or (1 shl i) else bits })

    // 以下は、描くスレッドだけが触る。
    private var egl: ShowEgl? = null
    private var painter: ShowPainter? = null
    private var screen: EGLSurface? = null
    private var recording: EGLSurface? = null
    private var lastRecorded = 0L
    private var firstRecorded = 0L
    /** 絵の動きをループに切り替えた時の位置。 */
    private var loopFrom: Float? = null
    private var caption: Bitmap? = null
    private var isRunning = false
    private var lastFrame = 0L

    private val state = ShowState()
    private val stage = Stage()
    private val light = Light(MOST_LINES)
    private val clock = BarClock()
    private val scenes = Picture.entries.associateWith { it.open() }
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

    fun record(loop: Loop) {
        handler.post { recordings.request(loop, System.nanoTime()) }
    }

    fun stopRecording() {
        handler.post { closeRecording() }
    }

    private fun closeRecording() {
        recording?.let { egl?.close(it) }
        recording = null
        recordings.finish()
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
        if (recordings.recorder?.isOver == true) closeRecording()
        recordings.advance(System.nanoTime()) { surface ->
            recording = egl?.open(surface)
            lastRecorded = 0L
        }
        light.clear()
        scenes.getValue(picture).draw(light, state, stage)
        paint(seconds)
        drawn++
        workNanos += System.nanoTime() - began
        if (began > reportAt) report()
    }

    private fun receive(nanos: Long, message: Int) {
        if (message and 0xFF == BAR_POSITION) {
            recordings.grid.mark(nanos, (message shr 8 and 0xFFFF) / BAR_SCALE, NativeEngine.stepsPerSecond())
        } else {
            state.onNote(nanos, message)
        }
    }

    private fun prepare(nanos: Long, seconds: Float) {
        do {
            val count = NativeEngine.takeShowNotes(notes)
            for (i in 0 until count) receive(notes[i * 2], notes[i * 2 + 1].toInt())
        } while (count == NOTE_BATCH)
        val pace = NativeEngine.stepsPerSecond()
        state.echo = Echo(if (pace > 0f) delaySteps / pace else 0f, delayFeedback, delaySend)
        val texture = texture
        stage.texture = texture
        state.chordSpeed = 9f - 7.5f * texture.calm
        state.advance(nanos)
        clock.advance(nanos, NativeEngine.barPosition(), pace)

        stage.nanos = nanos
        followLoop(nanos, seconds, pace)
        if (isMoving) stage.flow.advance(seconds)
        stage.bar = clock.position
        stage.tint = colors.main
        stage.second = colors.second
        stage.isMoving = isMoving
        val ease = 1f - exp(-seconds * 4f)
        senseEnvironment(seconds, ease)
        senseMotion(seconds, ease)
        senseMovements(ease)
        val tiltEase = if (isMoving) ease else 0f
        stage.tiltSide += (contributionOf("tilt_side") - stage.tiltSide) * tiltEase
        stage.tiltForward += (contributionOf("tilt_forward") - stage.tiltForward) * tiltEase
        stage.touchX = (sources.touchX.position * 2f - 1f) * HALF_WIDTH
        val reach = reach
        stage.touchY = 1f - 2f * (reach.endInclusive - sources.touchY.position * (reach.endInclusive - reach.start))
        touched = if (isTouched) 1f else (touched - seconds * 1.5f).coerceAtLeast(0f)
        stage.touch = touched * stage.share
    }

    /** ループを録る間、流れの速さを 1 周に合わせ、両端でセンサーの効きを消す。 */
    private fun followLoop(nanos: Long, seconds: Float, pace: Float) {
        val step = recordings.loopStepAt(nanos)
        val from = loopFrom
        if (step == null) {
            stage.flow.endLoop()
            stage.warp.endLoop()
            loopFrom = null
        } else if (from == null) {
            loopFrom = step
            for (flow in listOf(stage.flow, stage.warp)) flow.startLoop(recordings.loopLength / pace)
        } else if (isMoving) {
            for (flow in listOf(stage.flow, stage.warp)) flow.moveLoop((step - from) / recordings.loopLength)
        }
        val target = if (step == null) 1f else shareAt(step, recordings.loopLength)
        val most = seconds / SHARE_SECONDS
        stage.share += (target - stage.share).coerceIn(-most, most)
    }

    private val environment = sources.metered.filter { it.origin == Origin.ENVIRONMENT }
    private val byId = sources.all.associateBy { it.id }
    private val movements = FloatArray(Destination.entries.size)
    /** 前のコマでの値。まだ見ていないソースは NaN。 */
    private val lastValues = FloatArray(environment.size) { Float.NaN }
    private val stirs = FloatArray(environment.size)

    private val spun = Wander(TAU)
    private var touched = 0f

    private fun contributionOf(id: String) = (byId[id]?.contribution ?: 0f) * if (id in kept) 1f else stage.share

    /** ゆっくりとしか変わらない値も、変わった瞬間が目に見えるように、変化の勢いを別に持つ。 */
    private fun senseEnvironment(seconds: Float, ease: Float) {
        var sum = 0f
        var count = 0
        for ((i, source) in environment.withIndex()) {
            if (!source.isUsed || source.availability != Availability.ACTIVE || count == Stage.MOST_SENSES) continue
            val value = abs(source.contribution)
            val change = if (lastValues[i].isNaN()) 0f else abs(value - lastValues[i])
            lastValues[i] = value
            stirs[i] = (stirs[i] * exp(-seconds * STIR_FADE) + change * STIR_GAIN).coerceAtMost(1f)
            stage.senseValues[count] = value * stage.share
            stage.senseStirs[count] = stirs[i] * stage.share
            sum += value * stage.share
            count++
        }
        stage.senses = count
        val level = if (count == 0) 0f else sum / count
        stage.environment += (level - stage.environment) * ease
        stage.ambientLight += (contributionOf("light") - stage.ambientLight) * ease
        if (isMoving) stage.near += (contributionOf("proximity") - stage.near) * ease
        val busy = max(contributionOf("load"), max(contributionOf("cpu"), contributionOf("traffic")))
        stage.warpSpeed += (1f + busy * WARP_GAIN - stage.warpSpeed) * ease
        if (isMoving) stage.warp.advance(seconds * stage.warpSpeed)
    }

    private fun senseMotion(seconds: Float, ease: Float) {
        stage.shake = max(contributionOf("shake"), stage.shake - seconds * 1.2f)
        stage.spin += (contributionOf("spin") - stage.spin) * ease
        if (isMoving) spun.advance(seconds * stage.spin * SPIN_GAIN, stage.share)
        stage.turn = spun.angle
    }

    private fun senseMovements(ease: Float) {
        connections.movementsInto(movements, ::contributionOf)
        stage.padBrightness += (movements[Destination.PAD_BRIGHTNESS.ordinal] - stage.padBrightness) * ease
        stage.arpBrightness += (movements[Destination.ARP_BRIGHTNESS.ordinal] - stage.arpBrightness) * ease
        stage.reverb += (movements[Destination.REVERB_DEPTH.ordinal] - stage.reverb) * ease
        stage.rainForce += (movements[Destination.DRUM_DENSITY.ordinal] - stage.rainForce) * ease
        stage.rain += (texture.rain - stage.rain) * ease
    }

    private fun paint(seconds: Float) {
        val egl = egl ?: return
        val painter = painter ?: return
        painter.paint(light, stage, seconds, (drawn % 97).toFloat())
        joinLoop(painter)
        recordFrame(egl, painter)
        val screen = screen ?: return
        egl.use(screen)
        painter.copyTo(egl.widthOf(screen), egl.heightOf(screen))
        egl.show(screen)
    }

    /** くり返す録画では、終わりを最初の絵へ溶かす。画面にも同じ絵を見せる。 */
    private fun joinLoop(painter: ShowPainter) {
        val recorder = recordings.recorder?.takeIf { it.loops && recording != null } ?: return
        val left = recorder.endNanos - stage.nanos
        if (stage.nanos < recorder.startNanos || left <= 0) return
        if (lastRecorded == 0L) {
            painter.keep()
            firstRecorded = stage.nanos
        }
        if (left < JOINT_NANOS) {
            val share = 1f - left.toFloat() / JOINT_NANOS
            painter.mixKept(share * share * (3f - 2f * share))
        }
    }

    private fun recordFrame(egl: ShowEgl, painter: ShowPainter) {
        val recorder = recordings.recorder ?: return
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
        // くり返す時は、絵が音より長くならないように、最初の絵を 0 にする。
        egl.setTime(target, nanos - if (recorder.loops) firstRecorded else recorder.startNanos)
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

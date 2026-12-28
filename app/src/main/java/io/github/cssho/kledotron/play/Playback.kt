package io.github.cssho.kledotron.play

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.audio.EngineStatus
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.cast.Caster
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.record.SoundRecording
import io.github.cssho.kledotron.show.Recording
import io.github.cssho.kledotron.source.SourceRegistry

private const val STATUS_POLL_MILLIS = 200L
private const val BGM_TICK_MILLIS = 200L

/** 前の曲が消えたら、間を空けずに次の曲を始める。 */
private const val BGM_CHANGING_TICK_MILLIS = 30L
/** 離れている間に止めた時、また鳴らせるように通知を残す時間。 */
private const val IDLE_MILLIS = 10 * 60_000L

/**
 * 演奏の開始と停止。画面、通知、ほかのアプリの音などの出来事を受けて、エンジンとセンサーを動かす。
 *
 * 画面を離れても続くように、アプリ全体で 1 つ持つ。画面のスレッドで使う。
 */
class Playback(
    private val context: Context,
    private val settings: Settings,
    private val sources: SourceRegistry,
    private val midi: MidiOutput,
    private val sound: SoundRecording,
    private val caster: Caster,
    private val bgm: Bgm,
) {
    init {
        caster.onStopped = ::stop
    }

    private val rules = PlaybackRules(settings::continuesAway)
    private val focus = AudioFocus(context, ::focusChanged)
    private val main = Handler(Looper.getMainLooper())

    /** 画面と通知に見せる状態。電話などで一時的に止めている間も true。 */
    var isPlaying by mutableStateOf(false)
        private set
    var hasError by mutableStateOf(false)
        private set

    /** 今、音を出しているか。 */
    var isSounding = false
        private set
    private var isReading = false

    /** 再生ボタンで鳴らすのか。起動や復帰で自動で鳴る時は、いきなり大きな音を出さない。 */
    private var isPressed = false
    private var dropouts = 0

    private var service: PlaybackService? = null
    private var isServing = false

    private val watch = object : Runnable {
        override fun run() {
            if (NativeEngine.currentStatus == EngineStatus.ERROR) {
                hasError = true
                rules.stop()
                apply()
            } else {
                noteDropouts()
                main.postDelayed(this, STATUS_POLL_MILLIS)
            }
        }
    }
    /** BGM の残り時間は、鳴っている間だけ進める。 */
    private val countBgm = object : Runnable {
        private var last = 0L

        fun begin() {
            main.removeCallbacks(this)
            last = SystemClock.elapsedRealtime()
            main.postDelayed(this, BGM_TICK_MILLIS)
        }

        override fun run() {
            if (!bgm.isOn || !isSounding) return
            val now = SystemClock.elapsedRealtime()
            bgm.tick(now - last)
            last = now
            main.postDelayed(this, if (bgm.isChanging) BGM_CHANGING_TICK_MILLIS else BGM_TICK_MILLIS)
        }
    }
    private val endService = object : Runnable {
        override fun run() {
            // 書き終える前にサービスを終えると、アプリごと片付けられることがある。
            if (sound.state == Recording.Saving) {
                main.postDelayed(this, STATUS_POLL_MILLIS)
                return
            }
            isServing = false
            // この後はアプリごと片付けられることがあるので、機器を放したままにしない。
            if (!rules.isVisible) caster.disconnect()
            service?.finish()
            service = null
        }
    }

    /** 画面が作られた。[wantedSound] は、作り直された時の、前の状態。 */
    fun open(wantedSound: Boolean?) {
        // 離れている間も動いていたら、その状態のまま続ける。
        if (isServing) return
        if (wantedSound ?: true) rules.play() else rules.stop()
    }

    fun show() {
        report()
        rules.show()
        sources.setAway(false)
        apply()
    }

    fun leave() {
        rules.leave()
        sources.setAway(true)
        apply()
        report()
    }

    fun toggle() = if (isPlaying) stop() else play()

    fun play() {
        hasError = false
        rules.play()
        isPressed = true
        apply()
        isPressed = false
    }

    fun stop() {
        hasError = false
        rules.stop()
        apply()
    }

    /** BGM を始める。止まっていたら、鳴らし始める。 */
    fun startBgm(plan: BgmPlan) {
        bgm.start(plan)
        if (!bgm.isOn) return
        NativeEngine.setRelaxed(true)
        if (isPlaying) countBgm.begin() else play()
        service?.update()
    }

    fun endBgm() {
        bgm.stop()
        NativeEngine.setRelaxed(false)
        service?.update()
    }

    fun skipBgm() = bgm.skip(isSounding)

    fun losePhones() {
        // 端末からは鳴っていないので、イヤホンは関係ない。
        if (caster.isOn) return
        rules.losePhones()
        apply()
    }

    /** 最近のアプリの一覧から消された。 */
    fun quit() {
        bgm.stop()
        NativeEngine.setRelaxed(false)
        rules.stop()
        rules.leave()
        apply()
        main.removeCallbacks(endService)
        endService.run()
    }

    fun setContinuesAway(continues: Boolean) {
        settings.continueAway(continues)
        apply()
    }

    fun onServiceStarted(started: PlaybackService) {
        service = started
        if (!isServing) endService.run()
    }

    private fun focusChanged(change: AudioFocus.Change) {
        when (change) {
            AudioFocus.Change.INTERRUPTED -> rules.interrupt()
            AudioFocus.Change.RETURNED -> rules.endInterruption()
            AudioFocus.Change.LOST -> rules.yieldToOther(midi.isUsedByApp || caster.isOn)
        }
        apply()
    }

    /** [rules] に合わせて、変わった分だけ動かす。 */
    private fun apply() {
        if (rules.plays && !focus.isHeld) {
            when (focus.request()) {
                AudioFocus.Answer.GRANTED -> Unit
                AudioFocus.Answer.LATER -> rules.interrupt()
                AudioFocus.Answer.REFUSED -> rules.stop()
            }
        }
        if (!rules.plays && !rules.isInterrupted) focus.release()
        isPlaying = rules.wantsSound

        val plays = rules.plays
        val reads = rules.reads
        if (reads && !isReading) {
            sources.start()
            midi.start()
        }
        if (plays && !isSounding) {
            NativeEngine.start(isGentle = !isPressed)
            main.postDelayed(watch, STATUS_POLL_MILLIS)
        }
        if (!plays && isSounding) {
            main.removeCallbacks(watch)
            // 画面もサービスもないと、消えていく音を待つ間に、アプリごと止められることがある。
            if (hasError || !rules.isVisible && !isServing) sound.finish() else sound.finishWithFade()
            NativeEngine.stop()
        }
        if (!reads && isReading) {
            sources.stop()
            midi.stop()
        }
        val begins = plays && !isSounding
        isSounding = plays
        if (begins && bgm.isOn) countBgm.begin()
        caster.follow(plays)
        isReading = reads
        serve()
    }

    /** 画面外で鳴らせるのは、見えている間に始めたサービスがある時だけ。だから、鳴らし始めた時に始めておく。 */
    private fun serve() {
        val isWanted = settings.continuesAway && rules.wantsSound
        main.removeCallbacks(endService)
        when {
            isWanted && !isServing && rules.isVisible -> try {
                context.startService(Intent(context, PlaybackService::class.java))
                isServing = true
            } catch (error: IllegalStateException) {
                // まだ見えていないとみなされた。次に状態が変わった時に、また試す。
                Log.w("Kledotron", "playback service could not start", error)
            }
            !isWanted && isServing && (rules.isVisible || !settings.continuesAway) -> endService.run()
            !isWanted && isServing -> main.postDelayed(endService, IDLE_MILLIS)
        }
        service?.update()
    }

    /** どの曲のどこで音が途切れたかを、後から調べられるようにする。 */
    private fun noteDropouts() {
        val count = NativeEngine.xrunCount()
        if (count > dropouts) Log.i("Kledotron", "xrun +${count - dropouts} step=${NativeEngine.songStep()} changing=${bgm.isChanging}")
        dropouts = count
    }

    private fun report() {
        Log.i("Kledotron", NativeEngine.takeReport())
    }
}

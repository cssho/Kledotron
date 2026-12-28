package io.github.cssho.kledotron.source

import android.app.ActivityManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.Display
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.audio.NativeEngine
import kotlin.math.ln

private const val TICK_MILLIS = 20L
/** 画面に戻った直後などの長い空白で、範囲が一気に縮むのを防ぐ。 */
private const val MAX_TICK_SECONDS = 0.1f

private const val FAST_SENSOR_MICROS = 20_000
private const val SLOW_SENSOR_MICROS = 200_000
private const val LOAD_PERIOD_MILLIS = 1_000L
private const val THERMAL_PERIOD_MILLIS = 10_000L

/**
 * 全ソースの一覧。ソースを足す時は、クラスを書いて [all] に加えるだけでよい。
 *
 * @param onContributions 全ソースの寄与を、[all] の並び順で受け取る。配列は使い回す。
 * @param onWifiLevels 周辺 WiFi の電波の強さを、強い順に受け取る。
 * @param unusedIds 使わないソースの ID。
 * @param hearsRoom 「まわりの音」を有効にしてあるか。サンプルの録音などで許可をもらっただけでは、聞かない。
 */
class SourceRegistry(
    context: Context,
    private val onContributions: (FloatArray) -> Unit,
    private val onWifiLevels: (FloatArray) -> Unit,
    unusedIds: Set<String>,
    private val hearsRoom: () -> Boolean,
) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    val macros = listOf(
        MacroSource("macro_1", R.string.source_macro_1),
        MacroSource("macro_2", R.string.source_macro_2),
        MacroSource("macro_3", R.string.source_macro_3),
    )

    val touchX = TouchSource("touch_x", R.string.source_touch_x, touchNormalizer())
    val touchY = TouchSource("touch_y", R.string.source_touch_y, touchNormalizer())

    val wifiScan = WifiScanSource(
        "wifi_scan",
        R.string.source_wifi_scan,
        Normalizer(minSpan = 5f, shrinkSeconds = 600f, slewSeconds = 2f, bounds = 0f..1000f),
        context,
        context.getSystemService(WifiManager::class.java),
        context.getSystemService(LocationManager::class.java),
        ::passWifiLevels,
    )

    private val microphone = Microphone(context)

    val singing = SingingVoice(microphone)

    /** 大きさ、明るさの順。 */
    val microphones = listOf(
        MicrophoneSource(
            "mic_level",
            R.string.source_mic_level,
            Normalizer(minSpan = 24f, shrinkSeconds = 20f, slewSeconds = 0.02f, bounds = -90f..0f, restsAtLow = true),
            microphone,
            isEnabled = hearsRoom,
            read = NativeEngine::heardLevel,
        ),
        // 音がやむと、しばらくして真ん中に落ち着く。
        MicrophoneSource(
            "mic_tone",
            R.string.source_mic_tone,
            Normalizer(minSpan = 3f, shrinkSeconds = 8f, slewSeconds = 0.05f, bounds = 6f..14f),
            microphone,
            restsAtCenter = true,
            whileUnknown = 10f,
            isEnabled = hearsRoom,
            read = NativeEngine::heardTone,
        ),
    )

    /** マイクの音で演奏が動いているか。画面のスナップショットとして読める。 */
    val isListening get() = singing.isActive || microphones.any { it.isUsed && it.availability == Availability.ACTIVE }

    private val loads = listOf(
        load("cpu", R.string.source_cpu, minSpan = 0.2f, read = CpuFrequencyReader()),
        load(
            "thermal",
            R.string.source_thermal,
            minSpan = 0.1f,
            periodMillis = THERMAL_PERIOD_MILLIS,
            read = thermalReader(context.getSystemService(PowerManager::class.java)),
        ),
        load(
            "battery",
            R.string.source_battery,
            minSpan = 1f,
            read = batteryCurrentReader(context.getSystemService(BatteryManager::class.java)),
        ),
        load(
            "memory",
            R.string.source_memory,
            minSpan = 0.05f,
            read = memoryReader(context.getSystemService(ActivityManager::class.java)),
        ),
        load("traffic", R.string.source_traffic, minSpan = 3f, read = TrafficReader()),
    )

    /** つまみを除いた、値の動きを見せるソース。 */
    val metered: List<Source> = listOf(
        touchX,
        touchY,
        motion("tilt_side", R.string.source_tilt_side, Sensor.TYPE_GRAVITY, tiltNormalizer(), restsAtCenter = true) {
            tiltSideways(it[0], it[1], display.rotation)
        },
        motion("tilt_forward", R.string.source_tilt_forward, Sensor.TYPE_GRAVITY, tiltNormalizer(), restsAtCenter = true) {
            tiltForward(it[0], it[1], display.rotation)
        },
        motion("shake", R.string.source_shake, Sensor.TYPE_LINEAR_ACCELERATION, motionNormalizer(4f), toRaw = ::magnitude),
        motion("spin", R.string.source_spin, Sensor.TYPE_GYROSCOPE, motionNormalizer(2f), toRaw = ::magnitude),
        ambient("light", R.string.source_light, Sensor.TYPE_LIGHT, minSpan = 1f, slewSeconds = 0.15f) { ln(1f + it[0]) },
        proximity(),
        ambient("pressure", R.string.source_pressure, Sensor.TYPE_PRESSURE, minSpan = 0.5f, slewSeconds = 1f) { it[0] },
        ambient("magnetic", R.string.source_magnetic, Sensor.TYPE_MAGNETIC_FIELD, minSpan = 20f, slewSeconds = 0.3f, ::magnitude),
        WifiSignalSource(
            "wifi_signal",
            R.string.source_wifi_signal,
            Normalizer(minSpan = 10f, shrinkSeconds = 300f, slewSeconds = 1.5f),
            context.getSystemService(ConnectivityManager::class.java),
        ),
        wifiScan,
    ) + microphones + loads + PollingSource(
        "load",
        R.string.source_load,
        Normalizer(minSpan = 0.3f, shrinkSeconds = 300f, slewSeconds = 0.5f, bounds = 0f..1f),
        LOAD_PERIOD_MILLIS,
    ) { averageOfAvailable(loads.map { load -> load.value.takeIf { load.isUsed && load.availability == Availability.ACTIVE } }) }

    val all: List<Source> = macros + metered

    /** 使わない設定にできるソース。指とつまみは、いつも使う。 */
    /** 指を離した時に、タッチを真ん中へ戻すかを決める。 */
    fun returnTouch(returns: Boolean) {
        touchX.returnsToCenter = returns
        touchY.returnsToCenter = returns
    }

    fun releaseTouch() {
        touchX.release()
        touchY.release()
    }

    val switchable: List<Source> = metered - setOf(touchX, touchY)

    /** 画面に出すソース。 */
    val shown
        get() = metered.filter { source ->
            // 許可は 1 度で済むので、求める場所も 1 つにする。
            source.isUsed && !(source === microphones[1] && source.availability == Availability.NEEDS_PERMISSION)
        }

    init {
        for (source in switchable) source.isUsed = source.id !in unusedIds
    }

    private val handler = Handler(
        HandlerThread("sources", Process.THREAD_PRIORITY_DEFAULT).apply { start() }.looper,
    )
    private val contributions = FloatArray(all.size)
    private var lastTickMillis = 0L
    // 以下の 3 つは、ソース用のスレッドだけが触る。
    private var isStarted = false
    private var isChecking = false
    private var isAway = false

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val seconds = ((now - lastTickMillis) / 1000f).coerceAtMost(MAX_TICK_SECONDS)
            lastTickMillis = now
            all.forEachIndexed { index, source ->
                source.tick(seconds)
                contributions[index] = source.contribution
            }
            onContributions(contributions)
            handler.postDelayed(this, TICK_MILLIS)
        }
    }

    fun start() {
        handler.post {
            isStarted = true
            for (source in all) if (isNeeded(source)) source.start(handler)
            singing.start()
            tick.run()
        }
    }

    fun stop() {
        handler.post {
            isStarted = false
            handler.removeCallbacks(tick)
            for (source in all) if (isNeeded(source)) source.stop()
            singing.stop()
        }
    }

    /** 画面を離れている間は、位置情報の許可が効かないので、周辺 WiFi は最後の値を保つ。 */
    fun setAway(away: Boolean) {
        handler.post {
            if (isAway == away) return@post
            if (isStarted && away && isNeeded(wifiScan)) wifiScan.stop()
            isAway = away
            if (isStarted && !away && isNeeded(wifiScan)) wifiScan.start(handler)
        }
    }

    /** パッチが、マイクの声を歌わせるか。 */
    fun useVoice(isUsed: Boolean) {
        handler.post { singing.want(isUsed) }
    }

    /** ボコーダーのために、マイクの許可をもらった後に呼ぶ。 */
    fun restartVoice() {
        handler.post { if (isStarted) singing.start() }
    }

    /** 許可の状態が変わった後に呼ぶ。 */
    fun restart(source: Source) {
        handler.post {
            if (!isStarted || !isNeeded(source)) return@post
            source.stop()
            source.start(handler)
        }
    }

    /** 使わないソースは止め、画面にも出さない。接続は残るので、また使えば元どおり動く。 */
    fun setUsed(source: Source, isUsed: Boolean) {
        handler.post {
            val wasNeeded = isNeeded(source)
            source.isUsed = isUsed
            val needs = isNeeded(source)
            if (isStarted && needs && !wasNeeded) source.start(handler)
            if (isStarted && !needs && wasNeeded) source.stop()
            // その場所の和音は、使わない間は出さない。戻した時は、次に読んだ時から出る。
            if (source === wifiScan && !isUsed) onWifiLevels(FloatArray(0))
        }
    }

    /** 動作確認を始める。使わないソースも、確かめられるように動かす。 */
    fun startCheck() {
        handler.post {
            for (source in switchable) source.beginCheck(isStarted && isNeeded(source))
            if (isStarted) for (source in switchable) if (!isNeeded(source)) source.start(handler)
            isChecking = true
        }
    }

    fun stopCheck() {
        handler.post {
            isChecking = false
            if (isStarted) for (source in switchable) if (!isNeeded(source)) source.stop()
        }
    }

    private fun isNeeded(source: Source) =
        (source.isUsed || isChecking) && !(isAway && source === wifiScan)

    private fun passWifiLevels(levels: FloatArray) {
        if (wifiScan.isUsed) onWifiLevels(levels)
    }

    private fun touchNormalizer() =
        Normalizer(minSpan = 0.5f, shrinkSeconds = 300f, slewSeconds = 0.03f, bounds = 0f..1f)

    private fun tiltNormalizer() =
        Normalizer(minSpan = 0.3f, shrinkSeconds = 60f, slewSeconds = 0.05f, bounds = -1f..1f)

    /** 静止を 0 とする、大きさだけの値に使う。 */
    private fun motionNormalizer(minSpan: Float) =
        Normalizer(minSpan, shrinkSeconds = 20f, slewSeconds = 0.05f, bounds = 0f..Float.POSITIVE_INFINITY)

    private fun motion(
        id: String,
        label: Int,
        sensorType: Int,
        normalizer: Normalizer,
        restsAtCenter: Boolean = false,
        toRaw: (FloatArray) -> Float,
    ) = SensorSource(
        id, label, Origin.USER, normalizer, sensors, sensorType, FAST_SENSOR_MICROS, restsAtCenter, toRaw,
    )

    private fun ambient(
        id: String,
        label: Int,
        sensorType: Int,
        minSpan: Float,
        slewSeconds: Float,
        toRaw: (FloatArray) -> Float,
    ) = SensorSource(
        id,
        label,
        Origin.ENVIRONMENT,
        Normalizer(minSpan, shrinkSeconds = 120f, slewSeconds, bounds = 0f..Float.POSITIVE_INFINITY),
        sensors,
        sensorType,
        SLOW_SENSOR_MICROS,
        toRaw = toRaw,
    )

    /**
     * 近づくと 1 になる。多くの機種は「近い」と「遠い」の 2 値だけを、変わった時にだけ送る。
     * 値の決め方は機種で違う(5 と 0、32769 と 32768 など)ので、距離の大小だけを使う。
     */
    private fun proximity() = SensorSource(
        "proximity",
        R.string.source_proximity,
        Origin.ENVIRONMENT,
        Normalizer(minSpan = 1f, shrinkSeconds = 3600f, slewSeconds = 0.1f, restsAtLow = true),
        sensors,
        Sensor.TYPE_PROXIMITY,
        SLOW_SENSOR_MICROS,
    ) { -it[0] }

    private fun load(
        id: String,
        label: Int,
        minSpan: Float,
        periodMillis: Long = LOAD_PERIOD_MILLIS,
        read: () -> Float?,
    ) = PollingSource(
        id,
        label,
        Normalizer(minSpan, shrinkSeconds = 300f, slewSeconds = 0.5f, bounds = 0f..Float.POSITIVE_INFINITY),
        periodMillis,
        read,
    )
}

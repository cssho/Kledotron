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
import kotlin.math.ln

private const val TICK_MILLIS = 20L
/** 画面に戻った直後などの長い空白で、範囲が一気に縮むのを防ぐ。 */
private const val MAX_TICK_SECONDS = 0.1f

private const val FAST_SENSOR_MICROS = 20_000
private const val SLOW_SENSOR_MICROS = 200_000
private const val LOAD_PERIOD_MILLIS = 1_000L
private const val THERMAL_PERIOD_MILLIS = 10_000L

/** 全ソースの一覧。ソースを足す時は、クラスを書いて [all] に加えるだけでよい。 */
class SourceRegistry(context: Context) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    val touchX = TouchSource(R.string.source_touch_x, touchNormalizer())
    val touchY = TouchSource(R.string.source_touch_y, touchNormalizer())

    val wifiScan = WifiScanSource(
        R.string.source_wifi_scan,
        Normalizer(minSpan = 5f, shrinkSeconds = 600f, slewSeconds = 2f, bounds = 0f..1000f),
        context,
        context.getSystemService(WifiManager::class.java),
        context.getSystemService(LocationManager::class.java),
    )

    private val loads = listOf(
        load(R.string.source_cpu, minSpan = 0.2f, read = CpuFrequencyReader()),
        load(
            R.string.source_thermal,
            minSpan = 0.1f,
            periodMillis = THERMAL_PERIOD_MILLIS,
            read = thermalReader(context.getSystemService(PowerManager::class.java)),
        ),
        load(
            R.string.source_battery,
            minSpan = 1f,
            read = batteryCurrentReader(context.getSystemService(BatteryManager::class.java)),
        ),
        load(
            R.string.source_memory,
            minSpan = 0.05f,
            read = memoryReader(context.getSystemService(ActivityManager::class.java)),
        ),
        load(R.string.source_traffic, minSpan = 3f, read = TrafficReader()),
    )

    val all: List<Source> = listOf(
        touchX,
        touchY,
        motion(R.string.source_tilt_side, Sensor.TYPE_GRAVITY, tiltNormalizer()) {
            tiltSideways(it[0], it[1], display.rotation)
        },
        motion(R.string.source_tilt_forward, Sensor.TYPE_GRAVITY, tiltNormalizer()) {
            tiltForward(it[0], it[1], display.rotation)
        },
        motion(R.string.source_shake, Sensor.TYPE_LINEAR_ACCELERATION, motionNormalizer(minSpan = 4f), ::magnitude),
        motion(R.string.source_spin, Sensor.TYPE_GYROSCOPE, motionNormalizer(minSpan = 2f), ::magnitude),
        ambient(R.string.source_light, Sensor.TYPE_LIGHT, minSpan = 1f, slewSeconds = 0.15f) { ln(1f + it[0]) },
        proximity(),
        ambient(R.string.source_pressure, Sensor.TYPE_PRESSURE, minSpan = 0.5f, slewSeconds = 1f) { it[0] },
        ambient(R.string.source_magnetic, Sensor.TYPE_MAGNETIC_FIELD, minSpan = 20f, slewSeconds = 0.3f, ::magnitude),
        WifiSignalSource(
            R.string.source_wifi_signal,
            Normalizer(minSpan = 10f, shrinkSeconds = 300f, slewSeconds = 1.5f),
            context.getSystemService(ConnectivityManager::class.java),
        ),
        wifiScan,
    ) + loads + PollingSource(
        R.string.source_load,
        Normalizer(minSpan = 0.3f, shrinkSeconds = 300f, slewSeconds = 0.5f, bounds = 0f..1f),
        LOAD_PERIOD_MILLIS,
    ) { averageOfAvailable(loads.map { load -> load.value.takeIf { load.availability == Availability.ACTIVE } }) }

    private val handler = Handler(
        HandlerThread("sources", Process.THREAD_PRIORITY_DEFAULT).apply { start() }.looper,
    )
    private var lastTickMillis = 0L

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val seconds = ((now - lastTickMillis) / 1000f).coerceAtMost(MAX_TICK_SECONDS)
            lastTickMillis = now
            for (source in all) source.tick(seconds)
            handler.postDelayed(this, TICK_MILLIS)
        }
    }

    fun start() {
        handler.post {
            for (source in all) source.start(handler)
            tick.run()
        }
    }

    fun stop() {
        handler.post {
            handler.removeCallbacks(tick)
            for (source in all) source.stop()
        }
    }

    /** 許可の状態が変わった後に呼ぶ。 */
    fun restart(source: Source) {
        handler.post {
            source.stop()
            source.start(handler)
        }
    }

    private fun touchNormalizer() =
        Normalizer(minSpan = 0.5f, shrinkSeconds = 300f, slewSeconds = 0.03f, bounds = 0f..1f)

    private fun tiltNormalizer() =
        Normalizer(minSpan = 0.3f, shrinkSeconds = 60f, slewSeconds = 0.05f, bounds = -1f..1f)

    /** 静止を 0 とする、大きさだけの値に使う。 */
    private fun motionNormalizer(minSpan: Float) =
        Normalizer(minSpan, shrinkSeconds = 20f, slewSeconds = 0.05f, bounds = 0f..Float.POSITIVE_INFINITY)

    private fun motion(label: Int, sensorType: Int, normalizer: Normalizer, toRaw: (FloatArray) -> Float) =
        SensorSource(label, Origin.USER, normalizer, sensors, sensorType, FAST_SENSOR_MICROS, toRaw)

    private fun ambient(
        label: Int,
        sensorType: Int,
        minSpan: Float,
        slewSeconds: Float,
        toRaw: (FloatArray) -> Float,
    ) = SensorSource(
        label,
        Origin.ENVIRONMENT,
        Normalizer(minSpan, shrinkSeconds = 120f, slewSeconds, bounds = 0f..Float.POSITIVE_INFINITY),
        sensors,
        sensorType,
        SLOW_SENSOR_MICROS,
        toRaw,
    )

    /**
     * 近づくと 1 になる。多くの機種は「近い」と「遠い」の 2 値だけを、変わった時にだけ送る。
     * 値の決め方は機種で違う(5 と 0、32769 と 32768 など)ので、距離の大小だけを使う。
     */
    private fun proximity() = SensorSource(
        R.string.source_proximity,
        Origin.ENVIRONMENT,
        Normalizer(minSpan = 1f, shrinkSeconds = 3600f, slewSeconds = 0.1f, restsAtLow = true),
        sensors,
        Sensor.TYPE_PROXIMITY,
        SLOW_SENSOR_MICROS,
    ) { -it[0] }

    private fun load(
        label: Int,
        minSpan: Float,
        periodMillis: Long = LOAD_PERIOD_MILLIS,
        read: () -> Float?,
    ) = PollingSource(
        label,
        Normalizer(minSpan, shrinkSeconds = 300f, slewSeconds = 0.5f, bounds = 0f..Float.POSITIVE_INFINITY),
        periodMillis,
        read,
    )
}

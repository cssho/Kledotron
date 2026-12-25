package io.github.cssho.kledotron.source

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import androidx.annotation.StringRes

/** SensorManager のセンサー 1 つを使うソース。端末になければ「利用不可」になる。 */
class SensorSource(
    id: String,
    @StringRes label: Int,
    origin: Origin,
    normalizer: Normalizer,
    private val sensorManager: SensorManager,
    sensorType: Int,
    private val periodMicros: Int,
    restsAtCenter: Boolean = false,
    private val toRaw: (FloatArray) -> Float,
) : Source(id, label, origin, normalizer, restsAtCenter), SensorEventListener {
    private val sensor: Sensor? = sensorManager.getDefaultSensor(sensorType)

    override fun start(handler: Handler) {
        if (sensor == null || !sensorManager.registerListener(this, sensor, periodMicros, handler)) {
            report(null)
        }
    }

    override fun stop() = sensorManager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) = report(toRaw(event.values))

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}

package io.github.cssho.kledotron.source

import android.app.ActivityManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2

/** 全コアの「現在の周波数 / 最大周波数」の平均。機種によっては読めない。 */
class CpuFrequencyReader : () -> Float? {
    private class Core(val current: File, val maxKhz: Float)

    private val cores = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { index ->
        val directory = File("/sys/devices/system/cpu/cpu$index/cpufreq")
        val max = File(directory, "cpuinfo_max_freq").readNumber() ?: return@mapNotNull null
        Core(File(directory, "scaling_cur_freq"), max)
    }

    override fun invoke(): Float? =
        averageOfAvailable(cores.map { core -> core.current.readNumber()?.div(core.maxKhz) })

    private fun File.readNumber(): Float? = try {
        readText().trim().toFloatOrNull()
    } catch (_: IOException) {
        null
    }
}

/** 発熱の度合い。1 で性能の制限が始まる。頻繁に呼ぶと NaN が返る。 */
fun thermalReader(power: PowerManager): () -> Float? = { power.getThermalHeadroom(0) }

/** 電池に流れる電流。単位も桁も機種で違うので、何倍になったかで比べられるよう対数にする。 */
fun batteryCurrentReader(battery: BatteryManager): () -> Float? = {
    battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        .takeIf { it != Int.MIN_VALUE }
        ?.let { log2(abs(it).toFloat().coerceAtLeast(1f)) }
}

/** 使用中のメモリの割合。 */
fun memoryReader(activityManager: ActivityManager): () -> Float? {
    val info = ActivityManager.MemoryInfo()
    return {
        activityManager.getMemoryInfo(info)
        1f - info.availMem.toFloat() / info.totalMem
    }
}

/** 端末全体の 1 秒あたりの通信量(対数)。 */
class TrafficReader : () -> Float? {
    private var lastBytes = -1L
    private var lastMillis = 0L

    override fun invoke(): Float? {
        val received = TrafficStats.getTotalRxBytes()
        val sent = TrafficStats.getTotalTxBytes()
        val unsupported = TrafficStats.UNSUPPORTED.toLong()
        if (received == unsupported || sent == unsupported) return null

        val bytes = received + sent
        val now = SystemClock.elapsedRealtime()
        val seconds = (now - lastMillis) / 1000f
        val rate = if (lastBytes < 0 || seconds <= 0f) 0f else (bytes - lastBytes).coerceAtLeast(0) / seconds
        lastBytes = bytes
        lastMillis = now
        return ln(1f + rate)
    }
}

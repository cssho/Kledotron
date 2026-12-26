package io.github.cssho.kledotron.source

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Handler
import androidx.annotation.StringRes

/** フォアグラウンドのスキャンは 2 分に 4 回まで。 */
private const val SCAN_PERIOD_MILLIS = 35_000L

/**
 * 周辺 WiFi のアクセスポイントの数。ネットワーク名などは読まない。位置情報の許可が要る。
 *
 * @param onLevels 電波の強さ(0〜1)を強い順に受け取る。取れない時は空。その場所の和音になる。
 */
class WifiScanSource(
    id: String,
    @StringRes label: Int,
    normalizer: Normalizer,
    private val context: Context,
    private val wifi: WifiManager,
    private val location: LocationManager,
    private val onLevels: (FloatArray) -> Unit,
) : Source(id, label, Origin.ENVIRONMENT, normalizer) {
    private var handler: Handler? = null

    private val results = object : WifiManager.ScanResultsCallback() {
        override fun onScanResultsAvailable() = readResults()
    }

    private val scan = object : Runnable {
        @Suppress("DEPRECATION") // 代わりの API がなく、資料でも使用が案内されている。
        override fun run() {
            if (location.isLocationEnabled) wifi.startScan()
            readResults()
            handler?.postDelayed(this, SCAN_PERIOD_MILLIS)
        }
    }

    override fun start(handler: Handler) {
        if (!hasPermission(context)) {
            availability = Availability.NEEDS_PERMISSION
            return
        }
        this.handler = handler
        wifi.registerScanResultsCallback({ handler.post(it) }, results)
        handler.post(scan)
    }

    override fun stop() {
        handler?.let {
            it.removeCallbacks(scan)
            wifi.unregisterScanResultsCallback(results)
        }
        handler = null
    }

    @SuppressLint("MissingPermission") // start で確認済み。取り消されるとプロセスごと終了する。
    private fun readResults() {
        val levels = if (location.isLocationEnabled) wifi.scanResults.map { it.level } else null
        report(levels?.size?.toFloat())
        onLevels(chordLevels(levels.orEmpty()))
    }

    companion object {
        /** 「おおよその位置」だけの許可では、スキャンできない。 */
        fun hasPermission(context: Context) =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}

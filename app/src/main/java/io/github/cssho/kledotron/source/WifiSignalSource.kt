package io.github.cssho.kledotron.source

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Handler
import androidx.annotation.StringRes

private const val INVALID_RSSI = -127

/** 接続中の WiFi の電波強度(dBm)。ネットワーク名は読まないので、位置情報の許可は要らない。 */
class WifiSignalSource(
    id: String,
    @StringRes label: Int,
    normalizer: Normalizer,
    private val connectivity: ConnectivityManager,
) : Source(id, label, Origin.ENVIRONMENT, normalizer) {
    private var callback: ConnectivityManager.NetworkCallback? = null

    override fun start(handler: Handler) {
        // WiFi につながっていれば、登録の直後に最初の通知が来る。
        report(null)
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val newCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val rssi = (capabilities.transportInfo as? WifiInfo)?.rssi
                report(rssi?.takeIf { it > INVALID_RSSI }?.toFloat())
            }

            override fun onLost(network: Network) = report(null)
        }
        connectivity.registerNetworkCallback(request, newCallback, handler)
        callback = newCallback
    }

    override fun stop() {
        callback?.let(connectivity::unregisterNetworkCallback)
        callback = null
    }
}

package io.github.cssho.kledotron.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.audio.NativeEngine
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor

private const val DEFAULT_RATE = 48_000
private const val REPORT_MILLIS = 5_000L

data class CastDevice(val id: String, val name: String, val isOn: Boolean)

/** 同じネットワークの Cast 機器を探し、選んだ機器で演奏中の音を鳴らす。画面のスレッドで使う。 */
class Caster(private val context: Context, private val settings: Settings, private val worker: Executor) {
    val devices = mutableStateListOf<CastDevice>()
    var isUnavailable by mutableStateOf(false)
        private set
    var hasFailed by mutableStateOf(false)
        private set

    private var cast: CastContext? = null
    private var stream: CastStream? = null
    private var isLooking = false
    private val main = Handler(Looper.getMainLooper())
    private val router by lazy { MediaRouter.getInstance(context) }

    private val changes = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = list()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = list()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = list()
        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = list()
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = list()
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = load(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) = fail("session failed: $error")
        override fun onSessionEnded(session: CastSession, error: Int) = closeStream()
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    private val report = object : Runnable {
        override fun run() {
            val stream = stream ?: return
            val client = cast?.sessionManager?.currentCastSession?.remoteMediaClient
            val position = (client?.approximateStreamPosition ?: 0L) / 1000.0
            Log.i(
                "Kledotron",
                "cast: sent %.1f s, playing at %.1f s, state %s, listeners %d"
                    .format(stream.sentSeconds, position, client?.playerState, stream.listenerCount),
            )
            main.postDelayed(this, REPORT_MILLIS)
        }
    }

    /** 機器を探したか。ライブラリは利用状況を Google へ送るので、使う人が選ぶまで動かさない。 */
    var hasAsked by mutableStateOf(false)
        private set

    /** 機器を探し始める。 */
    fun ask() {
        hasAsked = true
        look()
    }

    /** 機器の一覧が見えている間だけ探す。電池を使うので、見えなくなったらやめる。 */
    fun look() {
        if (!hasAsked) return
        isLooking = true
        val ready = cast
        if (ready != null) return listen(ready)
        CastContext.getSharedInstance(context, worker).addOnCompleteListener { task ->
            // Google Play のない端末などでは使えない。ほかの機能には影響させない。
            if (!task.isSuccessful) {
                Log.w("Kledotron", "cast is unavailable", task.exception)
                isUnavailable = true
                return@addOnCompleteListener
            }
            isUnavailable = false
            if (cast == null) task.result.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
            cast = task.result
            if (isLooking) listen(task.result)
        }
    }

    fun stopLooking() {
        isLooking = false
        router.removeCallback(changes)
    }

    fun setOn(id: String, isOn: Boolean) {
        hasFailed = false
        if (isOn) {
            router.routes.firstOrNull { it.id == id }?.select()
        } else {
            cast?.sessionManager?.endCurrentSession(true)
        }
    }

    private fun listen(cast: CastContext) {
        val selector = cast.mergedSelector ?: return
        router.addCallback(selector, changes, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        list()
    }

    private fun list() {
        val selector = cast?.mergedSelector ?: return
        devices.clear()
        router.routes.filter { !it.isDefault && it.matchesSelector(selector) }
            .mapTo(devices) { CastDevice(it.id, it.name, it.isSelected) }
    }

    private fun load(session: CastSession) {
        closeStream()
        val client = session.remoteMediaClient ?: return fail("no media client")
        val address = localAddress() ?: return fail("no local network")
        val format = if (settings.castsCompressed) StreamFormat.AAC else StreamFormat.WAV
        val opened = try {
            CastStream(address, format, NativeEngine.sampleRate().takeIf { it > 0 } ?: DEFAULT_RATE)
        } catch (error: IOException) {
            return fail("no server: $error")
        }
        stream = opened
        val about = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK)
        about.putString(MediaMetadata.KEY_TITLE, "KLEDOTRON")
        val media = MediaInfo.Builder(opened.url)
            .setContentType(format.contentType)
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
            .setMetadata(about)
            .build()
        client.load(MediaLoadRequestData.Builder().setMediaInfo(media).setAutoplay(true).build())
            .setResultCallback { result ->
                if (!result.status.isSuccess) fail("load failed: ${result.status.statusCode}")
            }
        main.postDelayed(report, REPORT_MILLIS)
    }

    private fun fail(reason: String) {
        Log.w("Kledotron", "cast: $reason")
        hasFailed = true
        cast?.sessionManager?.endCurrentSession(true)
        closeStream()
    }

    private fun closeStream() {
        main.removeCallbacks(report)
        stream?.close()
        stream = null
    }

    /** 端末の、WiFi か有線でのアドレス。VPN や携帯回線の側では、機器から届かない。 */
    private fun localAddress(): InetAddress? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return manager.allNetworks.firstNotNullOfOrNull { network ->
            val abilities = manager.getNetworkCapabilities(network)
            val isLocal = abilities != null && !abilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (abilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    abilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            if (!isLocal) return@firstNotNullOfOrNull null
            manager.getLinkProperties(network)?.linkAddresses
                ?.firstNotNullOfOrNull { it.address as? Inet4Address }
        }
    }
}

package io.github.cssho.kledotron.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.audio.NativeEngine
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlin.math.roundToInt

private const val DEFAULT_RATE = 48_000
private const val REPORT_MILLIS = 5_000L

/** 切れた機器が、また見つかるのを待つ長さ。 */
private const val REJOIN_MILLIS = 120_000L
private const val REJOIN_RETRY_MILLIS = 5_000L

/** 音量ボタンで動かす刻み。 */
const val VOLUME_STEPS = 20

fun volumeStep(volume: Float) = (volume * VOLUME_STEPS).roundToInt()

data class CastDevice(val id: String, val name: String, val isOn: Boolean)

/** 押す直前に行が動いて、別の機器を選ばないように、後から見つかった機器は下に足す。 */
fun inShownOrder(shown: List<String>, found: List<CastDevice>) =
    found.sortedWith(compareBy({ shown.indexOf(it.id).takeIf { place -> place >= 0 } ?: shown.size }, { it.name }))

/**
 * 同じネットワークの Cast 機器を探し、選んだ機器で演奏中の音を鳴らす。画面のスレッドで使う。
 *
 * @param title 今の曲名。機器の画面に出す。
 */
class Caster(private val context: Context, private val worker: Executor, private val title: () -> String) {
    private val picture by lazy { context.resources.openRawResource(R.raw.cast_picture).use { it.readBytes() } }

    val devices = mutableStateListOf<CastDevice>()
    var isUnavailable by mutableStateOf(false)
        private set
    var hasFailed by mutableStateOf(false)
        private set

    /** つないでいる機器の名前。つないでいなければ null。 */
    var deviceName by mutableStateOf<String?>(null)
        private set
    val isOn get() = deviceName != null

    /** 切れた機器に、つなぎ直そうとしているか。その間も [deviceName] は残し、端末は無音のままにする。 */
    var isRejoining by mutableStateOf(false)
        private set

    /** つないでいる機器の音量(0〜1)。 */
    var volume by mutableFloatStateOf(0f)
        private set

    /** 機器の側で止められた時と、つながりが切れた時に呼ばれる。 */
    var onStopped: () -> Unit = {}

    private var isSounding = false
    /** 音が端末から機器へ移ったか。移るまでは、端末で鳴らし続ける。 */
    private var hasMoved = false
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var cast: CastContext? = null
    private var stream: CastStream? = null
    /** 今の [stream] を、機器が鳴らし始めたか。 */
    private var hasPlayed = false
    private var isLooking = false

    /** つないでいる、またはつなぎ直したい機器の番号。 */
    private var routeId: String? = null

    /** 人が切ったのではなく、ネットワークの都合で切れたか。 */
    private var isLost = false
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
        override fun onSessionStarted(session: CastSession, sessionId: String) = connect(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            if (!isRejoining) return fail("session failed: $error")
            Log.i("Kledotron", "cast: could not rejoin yet: $error")
            main.postDelayed(retry, REJOIN_RETRY_MILLIS)
        }
        override fun onSessionEnded(session: CastSession, error: Int) = release()
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            isLost = true
            cast?.sessionManager?.endCurrentSession(true)
        }
    }

    private val returns = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = retrySoon()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = retrySoon()
    }

    private val retry = Runnable {
        val route = router.routes.firstOrNull { it.id == routeId && it.isEnabled }
        if (isRejoining && route != null && !route.isSelected) {
            Log.i("Kledotron", "cast: rejoining")
            route.select()
        }
    }

    private val giveUp = Runnable {
        Log.i("Kledotron", "cast: gave up rejoining")
        forget()
        onStopped()
    }

    private val volumes = object : Cast.Listener() {
        override fun onVolumeChanged() = readVolume()
    }

    private val playerChanges = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val state = client?.playerState ?: return
            if (stream == null) return
            if (state == MediaStatus.PLAYER_STATE_PLAYING) {
                hasPlayed = true
                move()
            } else if (hasPlayed && (state == MediaStatus.PLAYER_STATE_PAUSED || state == MediaStatus.PLAYER_STATE_IDLE)) {
                // 機器の画面や声で止められた。生の音なので、続きからは鳴らせない。
                onStopped()
            }
        }
    }

    private val report = object : Runnable {
        override fun run() {
            val stream = stream ?: return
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
            if (isRejoining) routeId = id
            router.routes.firstOrNull { it.id == id }?.select()
        } else {
            disconnect()
        }
    }

    fun disconnect() {
        if (isRejoining) return giveUp.run()
        cast?.sessionManager?.endCurrentSession(true)
    }

    /** 演奏の開始と停止を、機器に伝える。 */
    fun follow(sounds: Boolean) {
        if (isSounding == sounds) return
        isSounding = sounds
        if (isRejoining && !sounds) return forget()
        if (!isOn) {
            // 切れて止まった後は、次に鳴らす時に、端末の音へ戻す。
            if (sounds) NativeEngine.setMuted(false)
            return
        }
        if (sounds) {
            move()
            load()
        } else {
            closeStream()
            client?.stop()
        }
    }

    /** 曲を変えた時に、鳴らしたまま、機器の画面の曲名を直す。 */
    fun retitle() {
        val stream = stream ?: return
        val client = client ?: return
        val item = client.currentItem ?: return
        val media = item.media ?: return
        if (media.metadata?.getString(MediaMetadata.KEY_TITLE) == title()) return
        media.writer.setMetadata(about(stream))
        client.queueUpdateItems(arrayOf(MediaQueueItem.Builder(item).build()), null).setResultCallback { result ->
            if (!result.status.isSuccess) Log.w("Kledotron", "cast: title failed: ${result.status.statusCode}")
        }
    }

    private fun about(stream: CastStream) = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
        putString(MediaMetadata.KEY_TITLE, title())
        putString(MediaMetadata.KEY_ARTIST, context.getString(R.string.app_name))
        addImage(WebImage(stream.pictureUrl.toUri()))
    }

    /** 音量ボタンの 1 回分だけ動かす。 */
    fun stepVolume(direction: Int) = changeVolume(volumeStep(volume) + direction)

    fun changeVolume(step: Int) = changeVolume(step.toFloat() / VOLUME_STEPS)

    fun changeVolume(wanted: Float) {
        val session = session ?: return
        val volume = wanted.coerceIn(0f, 1f)
        try {
            session.volume = volume.toDouble()
            this.volume = volume
        } catch (error: IOException) {
            Log.w("Kledotron", "cast volume failed", error)
        } catch (error: IllegalStateException) {
            Log.w("Kledotron", "cast volume failed", error)
        }
    }

    private fun readVolume() {
        volume = try {
            session?.volume?.toFloat() ?: return
        } catch (_: IllegalStateException) {
            return
        }
    }

    private fun connect(started: CastSession) {
        stopRejoining()
        isLost = false
        routeId = router.selectedRoute.id
        session = started
        client = started.remoteMediaClient?.also { it.registerCallback(playerChanges) }
        started.addCastListener(volumes)
        deviceName = started.castDevice?.friendlyName.orEmpty()
        readVolume()
        if (isSounding) load() else move()
    }

    /** 端末の音を消し、機器だけで鳴らす。 */
    private fun move() {
        hasMoved = true
        NativeEngine.setMuted(true)
    }

    private fun release() {
        closeStream()
        client?.unregisterCallback(playerChanges)
        session?.removeCastListener(volumes)
        client = null
        session = null
        // 機器ごと見えなくなったなら、人が切ったのではない。機器の側で止めた時は、一覧に残っている。
        val isGone = isLost || router.routes.none { it.id == routeId }
        isLost = false
        if (isGone && hasMoved && isSounding) return rejoin()
        deviceName = null
        // 急に端末から鳴り出さないように、演奏ごと止める。まだ端末で鳴っていたなら、そのまま続ける。
        if (hasMoved && isSounding) onStopped()
        hasMoved = false
        if (!isSounding) return
        NativeEngine.setMuted(false)
    }

    /** 機器がまた見つかるのを待つ。演奏は、端末を無音にしたまま続ける。 */
    private fun rejoin() {
        val selector = cast?.mergedSelector ?: return giveUp.run()
        Log.i("Kledotron", "cast: lost the device")
        isRejoining = true
        main.postDelayed(giveUp, REJOIN_MILLIS)
        router.addCallback(selector, returns, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        retrySoon()
    }

    private fun retrySoon() {
        main.removeCallbacks(retry)
        main.postDelayed(retry, 500)
    }

    private fun stopRejoining() {
        isRejoining = false
        router.removeCallback(returns)
        main.removeCallbacks(retry)
        main.removeCallbacks(giveUp)
    }

    private fun forget() {
        stopRejoining()
        deviceName = null
        hasMoved = false
    }

    private fun listen(cast: CastContext) {
        val selector = cast.mergedSelector ?: return
        router.addCallback(selector, changes, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        list()
    }

    private fun list() {
        val selector = cast?.mergedSelector ?: return
        val found = router.routes.filter { !it.isDefault && it.matchesSelector(selector) }
            .map { CastDevice(it.id, it.name, it.isSelected) }
        val shown = devices.map { it.id }
        devices.clear()
        devices += inShownOrder(shown, found)
    }

    private fun load() {
        closeStream()
        val client = client ?: return fail("no media client")
        val address = localAddress() ?: return fail("no local network")
        val opened = try {
            CastStream(address, NativeEngine.sampleRate().takeIf { it > 0 } ?: DEFAULT_RATE, picture)
        } catch (error: IOException) {
            return fail("no server: $error")
        }
        stream = opened
        val media = MediaInfo.Builder(opened.url)
            .setContentType(CONTENT_TYPE)
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
            .setMetadata(about(opened))
            .build()
        client.load(MediaLoadRequestData.Builder().setMediaInfo(media).setAutoplay(true).build())
            .setResultCallback { result ->
                // 待っている間に止めたり鳴らし直したりした分は、失敗ではない。
                if (!result.status.isSuccess && stream === opened) fail("load failed: ${result.status.statusCode}")
            }
        main.postDelayed(report, REPORT_MILLIS)
    }

    private fun fail(reason: String) {
        Log.w("Kledotron", "cast: $reason")
        hasFailed = true
        closeStream()
        disconnect()
    }

    private fun closeStream() {
        main.removeCallbacks(report)
        stream?.close()
        stream = null
        hasPlayed = false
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

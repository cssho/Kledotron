package io.github.cssho.kledotron.play

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import io.github.cssho.kledotron.KledotronApp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.cast.VOLUME_STEPS
import io.github.cssho.kledotron.cast.volumeStep
import io.github.cssho.kledotron.inLanguage
import io.github.cssho.kledotron.patch.shownName
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val CHANNEL = "playback"
private const val NOTIFICATION = 1
private const val ACTION_TOGGLE = "toggle"
private const val ACTION_DISMISS = "dismiss"
private const val ACTION_SKIP = "skip"

/** 画面を離れても演奏を続けるための、通知とメディアの操作。何をするかは [Playback] が決める。 */
class PlaybackService : Service() {
    private val bgm get() = (application as KledotronApp).bgm
    private val playback get() = (application as KledotronApp).playback
    private val patches get() = (application as KledotronApp).patchHolder
    private val words get() = inLanguage((application as KledotronApp).settings.language)
    private val title get() = patches.shownName
    private val sources get() = (application as KledotronApp).sources
    private val caster get() = (application as KledotronApp).caster
    private val scope = MainScope()
    private var isForeground = false
    private lateinit var session: MediaSession
    private var remote: VolumeProvider? = null
    private lateinit var wakeLock: PowerManager.WakeLock

    private val phones = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = playback.losePhones()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        update()
    }

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "Kledotron").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = playback.play()

                override fun onPause() = playback.stop()

                override fun onStop() = playback.stop()

                override fun onSkipToNext() = playback.skipBgm()
            })
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Kledotron:playback")
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, words.getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW),
        )
        ContextCompat.registerReceiver(
            this,
            phones,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        update()
        playback.onServiceStarted(this)
        scope.launch { snapshotFlow { listOf(patches.patch.name, sources.isListening, caster.deviceName, caster.isRejoining, (application as KledotronApp).settings.language) }.collect { update() } }
        scope.launch { snapshotFlow { caster.isOn }.collect(::routeVolume) }
        scope.launch { snapshotFlow { caster.volume }.collect { remote?.currentVolume = volumeStep(it) } }
    }

    /** つないでいる間は、音量ボタンで機器の音量を変える。 */
    private fun routeVolume(isRemote: Boolean) {
        val provider = if (isRemote) CastVolume() else null
        remote = provider
        if (provider != null) {
            session.setPlaybackToRemote(provider)
        } else {
            session.setPlaybackToLocal(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        }
    }

    private inner class CastVolume :
        VolumeProvider(VOLUME_CONTROL_ABSOLUTE, VOLUME_STEPS, volumeStep(caster.volume)) {
        override fun onSetVolumeTo(volume: Int) = caster.changeVolume(volume)

        override fun onAdjustVolume(direction: Int) = caster.stepVolume(direction)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> playback.toggle()
            ACTION_SKIP -> playback.skipBgm()
            ACTION_DISMISS -> if (!playback.isPlaying) playback.quit()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) = playback.quit()

    override fun onBind(intent: Intent?): IBinder? = null

    fun update() {
        refresh()
        try {
            startForeground(NOTIFICATION, notification(), types())
            isForeground = true
        } catch (error: SecurityException) {
            // 画面を離れた後は、マイクを足せない。すでに出ているものは、そのまま続く。
            Log.w("Kledotron", "playback service could not use the microphone", error)
            if (!isForeground) startForeground(NOTIFICATION, notification(), FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (error: IllegalStateException) {
            // 始まる前に、画面を離れた。
            Log.w("Kledotron", "playback service could not come to the foreground", error)
        }
    }

    /** 画面を離れても、演奏と一緒にマイクを聞き続ける。 */
    private fun types() = if (sources.isListening) {
        FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or FOREGROUND_SERVICE_TYPE_MICROPHONE
    } else {
        FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    }

    fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(phones)
        session.release()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    @SuppressLint("WakelockTimeout") // 鳴っている間だけ持つ。長さは決まっていない。
    private fun refresh() {
        // 画面が消えても、センサーを読み続ける。
        if (playback.isSounding && !wakeLock.isHeld) wakeLock.acquire()
        if (!playback.isSounding && wakeLock.isHeld) wakeLock.release()
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, words.getString(R.string.app_name))
                .build(),
        )
        val state = if (playback.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                        (if (bgm.isOn) PlaybackState.ACTION_SKIP_TO_NEXT else 0L),
                )
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
        session.isActive = true
    }

    private fun notification(): Notification {
        val isPlaying = playback.isPlaying
        val toggle = Notification.Action.Builder(
            Icon.createWithResource(this, if (isPlaying) R.drawable.ic_stop else R.drawable.ic_play),
            words.getString(if (isPlaying) R.string.stop else R.string.play),
            command(ACTION_TOGGLE),
        ).build()
        val skip = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_next),
            words.getString(R.string.bgm_next),
            command(ACTION_SKIP),
        ).build()
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(caster.deviceName?.let { words.getString(if (caster.isRejoining) R.string.cast_rejoining else R.string.cast_playing_on, it) } ?: getString(R.string.app_name))
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    packageManager.getLaunchIntentForPackage(packageName),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setDeleteIntent(command(ACTION_DISMISS))
            .addAction(toggle)
            .apply { if (bgm.isOn) addAction(skip) }
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setShowWhen(false)
            .setOngoing(isPlaying)
            .build()
    }

    private fun command(action: String): PendingIntent = PendingIntent.getService(
        this,
        0,
        Intent(this, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE,
    )
}

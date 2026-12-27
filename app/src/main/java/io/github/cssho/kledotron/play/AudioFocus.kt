package io.github.cssho.kledotron.play

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/** ほかのアプリの音と譲り合う。短い通知音の間は、Android が音量を下げる。画面のスレッドで使う。 */
class AudioFocus(context: Context, private val onChange: (Change) -> Unit) {
    enum class Change { INTERRUPTED, RETURNED, LOST }

    enum class Answer { GRANTED, LATER, REFUSED }

    private val manager = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        .setAcceptsDelayedFocusGain(true)
        .setOnAudioFocusChangeListener(::changed, Handler(Looper.getMainLooper()))
        .build()

    /** 求めてから、[release] するまで。 */
    var isHeld = false
        private set

    fun request(): Answer {
        val answer = when (manager.requestAudioFocus(request)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> Answer.GRANTED
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> Answer.LATER
            else -> Answer.REFUSED
        }
        isHeld = answer != Answer.REFUSED
        return answer
    }

    fun release() {
        if (!isHeld) return
        isHeld = false
        manager.abandonAudioFocusRequest(request)
    }

    private fun changed(change: Int) {
        // 手放した後に、前の知らせが遅れて届くことがある。
        if (!isHeld) return
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> onChange(Change.RETURNED)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onChange(Change.INTERRUPTED)
            AudioManager.AUDIOFOCUS_LOSS -> onChange(Change.LOST)
        }
    }
}

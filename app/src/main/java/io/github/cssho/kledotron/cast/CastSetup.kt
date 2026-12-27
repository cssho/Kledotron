package io.github.cssho.kledotron.cast

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions

/** Cast ライブラリが、名前で探して読む設定。 */
class CastSetup : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        // 通知と操作は PlaybackService が出すので、ライブラリの分は使わない。
        val media = CastMediaOptions.Builder().setNotificationOptions(null).setMediaSessionEnabled(false).build()
        return CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setCastMediaOptions(media)
            // 配信の URL は毎回変わるので、前のつながりには戻れない。
            .setResumeSavedSession(false)
            .setEnableReconnectionService(false)
            .setStopReceiverApplicationWhenEndingSession(true)
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

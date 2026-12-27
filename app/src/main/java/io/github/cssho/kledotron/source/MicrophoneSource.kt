package io.github.cssho.kledotron.source

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import androidx.annotation.StringRes
import io.github.cssho.kledotron.audio.NativeEngine

private const val PERIOD_MILLIS = 20L

/** 開いてからこれだけ値が来なければ、使えないとみなす。来るまで待ち続ける。 */
private const val PATIENCE_MILLIS = 3_000L

/** マイクを使うソースがある間だけ、マイクを開く。ソース用のスレッドだけが触る。 */
class Microphone(private val context: Context) {
    private val users = mutableSetOf<Source>()

    /** @return 許可がなければ false。 */
    fun open(user: Source): Boolean {
        val permission = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        if (permission != PackageManager.PERMISSION_GRANTED) return false
        if (users.isEmpty()) NativeEngine.listen(true)
        users += user
        return true
    }

    fun close(user: Source) {
        if (users.remove(user) && users.isEmpty()) NativeEngine.listen(false)
    }
}

/** マイクの音から読んだ値。[read] は、まだ値がない時に NaN を返す。 */
class MicrophoneSource(
    id: String,
    @StringRes label: Int,
    normalizer: Normalizer,
    private val microphone: Microphone,
    restsAtCenter: Boolean = false,
    /** 静かで値が決まらない間に、代わりに使う値。null なら、値が来ないのは故障とみなす。 */
    private val whileUnknown: Float? = null,
    private val read: () -> Float,
) : Source(id, label, Origin.ENVIRONMENT, normalizer, restsAtCenter) {
    private var handler: Handler? = null
    private var waited = 0L

    private val poll = object : Runnable {
        override fun run() {
            val result = read()
            if (result.isFinite()) {
                waited = 0L
                report(result)
            } else if (whileUnknown != null) {
                report(whileUnknown)
            } else {
                waited += PERIOD_MILLIS
                if (waited >= PATIENCE_MILLIS) report(null)
            }
            handler?.postDelayed(this, PERIOD_MILLIS)
        }
    }

    override fun start(handler: Handler) {
        if (!microphone.open(this)) {
            availability = Availability.NEEDS_PERMISSION
            return
        }
        this.handler = handler
        waited = 0L
        handler.post(poll)
    }

    override fun stop() {
        handler?.removeCallbacks(poll)
        handler = null
        microphone.close(this)
    }
}

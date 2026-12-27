package io.github.cssho.kledotron.source

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.audio.NativeEngine

private const val PERIOD_MILLIS = 20L

/** 開いてからこれだけ値が来なければ、使えないとみなす。来るまで待ち続ける。 */
private const val PATIENCE_MILLIS = 3_000L

/** 使う人がいる間だけ、マイクを開く。ソース用のスレッドだけが触る。 */
class Microphone(private val context: Context) {
    private val users = mutableSetOf<Any>()

    /** @return 許可がなければ false。 */
    fun open(user: Any): Boolean {
        val permission = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        if (permission != PackageManager.PERMISSION_GRANTED) return false
        if (users.isEmpty()) NativeEngine.listen(true)
        users += user
        return true
    }

    fun close(user: Any) {
        if (users.remove(user) && users.isEmpty()) NativeEngine.listen(false)
    }
}

/** ボコーダーがマイクを使うかどうか。パッチがボコーダーを使う間だけ開く。[start] からの 3 つは、ソース用のスレッドから呼ぶ。 */
class SingingVoice(private val microphone: Microphone) {
    private var isRunning = false
    private var isWanted = false

    var isActive by mutableStateOf(false)
        private set
    var needsPermission by mutableStateOf(false)
        private set

    fun start() {
        isRunning = true
        apply()
    }

    fun stop() {
        isRunning = false
        apply()
    }

    fun want(wanted: Boolean) {
        isWanted = wanted
        apply()
    }

    private fun apply() {
        val opens = isRunning && isWanted
        if (!opens) microphone.close(this)
        isActive = opens && microphone.open(this)
        // 止まっている間は確かめられないので、前の答えを残す。
        if (opens || !isWanted) needsPermission = opens && !isActive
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
    /** 使う人が「有効にする」を押したか。許可があるだけでは聞かない。 */
    private val isEnabled: () -> Boolean,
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
        if (!isEnabled() || !microphone.open(this)) {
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

package io.github.cssho.kledotron.source

import android.os.Handler
import androidx.annotation.StringRes

/** これだけ続けて取れなければ、その端末では使えないとみなす。 */
private const val FAILURES_UNTIL_UNAVAILABLE = 3

/** 一定の間隔で値を読みに行くソース。[read] は、取れない時に null か NaN を返す。 */
class PollingSource(
    id: String,
    @StringRes label: Int,
    normalizer: Normalizer,
    private val periodMillis: Long,
    private val read: () -> Float?,
) : Source(id, label, Origin.ENVIRONMENT, normalizer) {
    private var handler: Handler? = null
    private var failures = 0

    private val poll = object : Runnable {
        override fun run() {
            val result = read()
            if (result != null && result.isFinite()) {
                failures = 0
                report(result)
            } else if (++failures >= FAILURES_UNTIL_UNAVAILABLE) {
                report(null)
            }
            handler?.postDelayed(this, periodMillis)
        }
    }

    override fun start(handler: Handler) {
        this.handler = handler
        failures = 0
        handler.post(poll)
    }

    override fun stop() {
        handler?.removeCallbacks(poll)
        handler = null
    }
}

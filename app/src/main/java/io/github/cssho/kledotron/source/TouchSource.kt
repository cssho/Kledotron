package io.github.cssho.kledotron.source

import android.os.Handler
import androidx.annotation.StringRes

/** XY パッドの 1 軸。指を離すと最後の値を保つ。 */
class TouchSource(@StringRes label: Int, normalizer: Normalizer) :
    Source(label, Origin.USER, normalizer) {

    override fun start(handler: Handler) {
        if (raw.isNaN()) raw = 0.5f
        report(raw)
    }

    override fun stop() = Unit

    fun moveTo(position: Float) {
        raw = position.coerceIn(0f, 1f)
    }
}

package io.github.cssho.kledotron.source

import android.os.Handler
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

/** XY パッドの 1 軸。指を離すと最後の値を保つ。 */
class TouchSource(id: String, @StringRes label: Int, normalizer: Normalizer) :
    Source(id, label, Origin.USER, normalizer, restsAtCenter = true) {

    /** 指の位置(0〜1)。画面を切り替えても残るように、パッドではなくここで持つ。 */
    var position by mutableFloatStateOf(0.5f)
        private set

    override fun start(handler: Handler) = report(position)

    override fun stop() = Unit

    fun moveTo(newPosition: Float) {
        position = newPosition.coerceIn(0f, 1f)
        raw = position
    }
}

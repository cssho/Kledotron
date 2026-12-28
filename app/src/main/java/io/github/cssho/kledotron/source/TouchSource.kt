package io.github.cssho.kledotron.source

import android.os.Handler
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

private const val CENTER = 0.5f

/** XY パッドの 1 軸。指を離すと、最後の値を保つか、真ん中へ戻る。 */
class TouchSource(id: String, @StringRes label: Int, private val normalizer: Normalizer) :
    Source(id, label, Origin.USER, normalizer, restsAtCenter = true) {

    /** 指の位置(0〜1)。画面を切り替えても残るように、パッドではなくここで持つ。 */
    var position by mutableFloatStateOf(CENTER)
        private set

    /** 指を離した時に、音に効かない真ん中へ戻すか。 */
    var returnsToCenter = false
        set(returns) {
            field = returns
            normalizer.center = if (returns) CENTER else null
            release()
        }

    /** 指を離した。 */
    fun release() {
        if (returnsToCenter) moveTo(CENTER)
    }

    override fun start(handler: Handler) = report(position)

    override fun stop() = Unit

    fun moveTo(newPosition: Float) {
        position = newPosition.coerceIn(0f, 1f)
        raw = position
    }
}

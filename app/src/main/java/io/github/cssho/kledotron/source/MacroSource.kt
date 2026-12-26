package io.github.cssho.kledotron.source

import android.os.Handler
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** プレイ画面のマクロつまみ。名前と、どこにつながるかはパッチが決める。 */
class MacroSource(id: String, @StringRes label: Int) : Source(
    id,
    label,
    Origin.USER,
    // 範囲を 0〜1 に固定し、つまみの位置をそのまま値にする。
    Normalizer(minSpan = 1f, shrinkSeconds = 300f, slewSeconds = 0.03f, bounds = 0f..1f),
    restsAtCenter = true,
) {
    override var customName by mutableStateOf<String?>(null)

    /** つまみの位置(0〜1)。真ん中が「変化なし」。 */
    var position by mutableFloatStateOf(0.5f)
        private set

    override fun start(handler: Handler) = report(position)

    override fun stop() = Unit

    fun moveTo(newPosition: Float) {
        position = newPosition.coerceIn(0f, 1f)
        raw = position
    }
}

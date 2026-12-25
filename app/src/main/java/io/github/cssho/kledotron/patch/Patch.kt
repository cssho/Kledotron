package io.github.cssho.kledotron.patch

import androidx.annotation.StringRes
import io.github.cssho.kledotron.R

/** 変調の送り先。並びは Rust 側の `Destination` の値と一致させる。[id] は保存に使うので変えない。 */
enum class Destination(val id: String, @param:StringRes val label: Int) {
    PITCH("pitch", R.string.destination_pitch),
    VOLUME("volume", R.string.destination_volume),
    BRIGHTNESS("brightness", R.string.destination_brightness),
    DENSITY("density", R.string.destination_density),
    TEMPO("tempo", R.string.destination_tempo),
}

/** ソースと送り先の組。同じ組の接続は 1 本だけ。 */
data class Route(val sourceId: String, val destination: Destination)

/** 接続の一覧。値は量(-1〜+1)。 */
data class Patch(val connections: Map<Route, Float> = emptyMap()) {
    fun with(route: Route, amount: Float) = Patch(connections + (route to amount.coerceIn(-1f, 1f)))

    fun without(route: Route) = Patch(connections - route)

    fun countFrom(sourceId: String): Int = connections.keys.count { it.sourceId == sourceId }

    companion object {
        /** 何も設定しなくても演奏できるように、最初からつないでおくもの。 */
        val INITIAL = Patch(
            mapOf(
                Route("touch_x", Destination.PITCH) to 1f,
                Route("touch_y", Destination.BRIGHTNESS) to 1f,
                Route("shake", Destination.DENSITY) to 1f,
            ),
        )
    }
}

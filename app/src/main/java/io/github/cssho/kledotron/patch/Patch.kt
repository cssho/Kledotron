package io.github.cssho.kledotron.patch

/** ソースと送り先の組。同じ組の接続は 1 本だけ。 */
data class Route(val sourceId: String, val destination: Destination)

/** マクロつまみの名前と位置(0〜1、真ん中が「変化なし」)。 */
data class Macro(val name: String, val position: Float = 0.5f)

/**
 * 1 曲分の設定。
 *
 * @param sound 進行、リズム、音色の JSON。画面からは [Theory] と [Timbre] で読み書きする。
 * @param connections 接続の一覧。値は量(-1〜+1)。
 * @param color ショー画面での演奏の色(0xRRGGBB)。null なら、キーから決める。
 */
data class Patch(
    val name: String,
    val sound: String,
    val macros: List<Macro> = emptyList(),
    val connections: Map<Route, Float> = emptyMap(),
    val color: Int? = null,
) {
    fun with(route: Route, amount: Float) = copy(connections = connections + (route to amount.coerceIn(-1f, 1f)))

    fun without(route: Route) = copy(connections = connections - route)

    fun countFrom(sourceId: String, section: Section? = null): Int =
        connections.keys.count { it.sourceId == sourceId && (section == null || it.destination.section == section) }

    /** つまみの位置だけを [other] に合わせる。 */
    fun withPositionsOf(other: Patch) = copy(
        macros = macros.mapIndexed { index, macro ->
            macro.copy(position = other.macros.getOrNull(index)?.position ?: macro.position)
        },
    )

    /** 保存するかどうかを確かめるべき違いがあるか。つまみの位置は演奏で動くので、違いに数えない。 */
    fun differsFrom(other: Patch): Boolean = sound != other.sound || connections != other.connections
}

package io.github.cssho.kledotron.patch

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

private const val KEY_LAST_PATCH = "last_patch"

/**
 * 今の接続。変更をすぐ音に反映し、最後の状態を保存する。画面のスレッドで使う。
 *
 * @param sourceIds 音声エンジンでの番号の順に並べたソースの ID。
 */
class PatchHolder(
    private val preferences: SharedPreferences,
    private val sourceIds: List<String>,
    private val setAmount: (source: Int, destination: Int, amount: Float) -> Unit,
) {
    var patch by mutableStateOf(
        preferences.getString(KEY_LAST_PATCH, null)
            ?.let { patchFromJson(it, sourceIds.toSet()) }
            ?: Patch.INITIAL,
    )
        private set

    init {
        for ((route, amount) in patch.connections) send(route, amount)
    }

    /** つなぐ、または量を変える。つまみを動かしている間は [save] を呼ばず、離した時に呼ぶ。 */
    fun connect(route: Route, amount: Float) {
        patch = patch.with(route, amount)
        send(route, patch.connections.getValue(route))
    }

    fun disconnect(route: Route) {
        patch = patch.without(route)
        send(route, 0f)
        save()
    }

    fun save() = preferences.edit { putString(KEY_LAST_PATCH, patch.toJson()) }

    private fun send(route: Route, amount: Float) =
        setAmount(sourceIds.indexOf(route.sourceId), route.destination.ordinal, amount)
}

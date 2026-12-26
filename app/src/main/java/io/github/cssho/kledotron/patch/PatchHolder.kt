package io.github.cssho.kledotron.patch

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue

/** 音声エンジンとつまみに、パッチの中身を反映する。 */
interface PatchOutput {
    /** 読めない音なら、今の音のままで false を返す。 */
    fun setSound(json: String): Boolean

    fun setAmount(route: Route, amount: Float)

    fun setMacros(macros: List<Macro>)
}

/** アプリを終了しても残す、最後の状態。 */
interface LastState {
    var patch: String?
    var entryId: String?

    /** 接続を変えたまま、保存していなかったか。 */
    var isModified: Boolean
}

/** 今のパッチ。変更をすぐ音に反映し、最後の状態を保存する。画面のスレッドで使う。 */
class PatchHolder(
    private val library: PatchLibrary,
    private val lastState: LastState,
    private val output: PatchOutput,
    private val knownSources: Set<String>,
) {
    var entries by mutableStateOf(library.entries())
        private set

    /** 今のパッチの元になった項目。削除された後は null。 */
    var currentId by mutableStateOf<String?>(PatchLibrary.FIRST)
        private set

    /** 保存してある中身。今のパッチとの違いを調べるのに使う。 */
    private var saved by mutableStateOf<Patch?>(null)

    private val first = checkNotNull(library.load(PatchLibrary.FIRST)) { "the bundled preset is broken" }

    var patch by mutableStateOf(first)
        private set

    /**
     * [patch] の接続。つまみを動かしただけの時は変わらないので、画面の計算をやり直さずに済む。
     *
     * 比べ方を省くと、これを読む derivedStateOf は、中身が同じでも計算し直す。
     */
    val connections by derivedStateOf(referentialEqualityPolicy()) { patch.connections }

    val isModified by derivedStateOf { saved?.let(patch::differsFrom) ?: true }

    init {
        if (!restore()) {
            currentId = PatchLibrary.FIRST
            saved = first
            check(output.setSound(first.sound)) { "the bundled preset is broken" }
            show(first)
        }
        saveLastState()
    }

    /** 今のパッチを上書き保存できるか。内蔵プリセットには上書きできない。 */
    val canOverwrite: Boolean get() = entries.any { it.id == currentId && !it.isPreset }

    /** つなぐ、または量を変える。つまみを動かしている間は [saveLastState] を呼ばず、離した時に呼ぶ。 */
    fun connect(route: Route, amount: Float) {
        patch = patch.with(route, amount)
        output.setAmount(route, patch.connections.getValue(route))
    }

    fun disconnect(route: Route) {
        patch = patch.without(route)
        output.setAmount(route, 0f)
        saveLastState()
    }

    fun setMacroPosition(index: Int, position: Float) {
        patch = patch.copy(macros = patch.macros.mapIndexed { i, m -> if (i == index) m.copy(position = position) else m })
    }

    fun saveLastState() {
        lastState.patch = patch.toJson()
        lastState.entryId = currentId
        lastState.isModified = isModified
    }

    /** 別のパッチに切り替える。今の変更は捨てる。 */
    fun select(id: String): Boolean {
        val next = library.load(id) ?: return false
        if (!output.setSound(next.sound)) return false
        currentId = id
        saved = next
        show(next)
        saveLastState()
        return true
    }

    fun saveAs(name: String): Boolean {
        val named = patch.copy(name = name)
        val id = library.add(named) ?: return false
        currentId = id
        markSaved(named)
        return true
    }

    fun overwrite(): Boolean {
        val id = currentId?.takeIf { canOverwrite } ?: return false
        return library.overwrite(id, patch).also { if (it) markSaved(patch) }
    }

    fun rename(id: String, name: String): Boolean {
        val renamed = library.load(id)?.copy(name = name) ?: return false
        if (!library.overwrite(id, renamed)) return false
        if (id == currentId) {
            patch = patch.copy(name = name)
            saveLastState()
        }
        entries = library.entries()
        return true
    }

    /** 今鳴っているパッチを消しても、音はそのまま残る。 */
    fun delete(id: String) {
        library.delete(id)
        if (id == currentId) {
            currentId = null
            saved = null
            saveLastState()
        }
        entries = library.entries()
    }

    private fun restore(): Boolean {
        val json = lastState.patch ?: return false
        val inherited = version1Connections(json, knownSources)
        val last = if (inherited != null) {
            first.copy(connections = inherited)
        } else {
            val stored = patchFromJson(json, knownSources) ?: return false
            // 何も変えていなければ、アプリの更新で直したプリセットの音を使う。
            val original = lastState.entryId?.takeUnless { lastState.isModified }?.let(library::load)
            original?.withPositionsOf(stored) ?: stored
        }
        if (!output.setSound(last.sound)) return false
        currentId = if (inherited != null) PatchLibrary.FIRST else lastState.entryId
        saved = currentId?.let(library::load)
        show(last)
        return true
    }

    /** 接続とつまみを入れ替える。音の設定は、先に渡しておく。 */
    private fun show(next: Patch) {
        for (route in patch.connections.keys - next.connections.keys) output.setAmount(route, 0f)
        for ((route, amount) in next.connections) output.setAmount(route, amount)
        output.setMacros(next.macros)
        patch = next
    }

    private fun markSaved(savedPatch: Patch) {
        patch = savedPatch
        saved = savedPatch
        entries = library.entries()
        saveLastState()
    }
}

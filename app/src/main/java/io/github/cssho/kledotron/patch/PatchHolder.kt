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

    /** [setSound] と同じだが、曲の中での位置を変えない。 */
    fun editSound(json: String): Boolean

    fun setAmount(route: Route, amount: Float)

    fun setMacros(macros: List<Macro>)

    /** 1 つのパートだけを聴かせる。null なら全部を鳴らす。 */
    fun setSolo(part: TimbrePart?)
}

/** アプリを終了しても残す、最後の状態。 */
interface LastState {
    var patch: String?
    var entryId: String?

    /** 接続や曲を変えたまま、保存していなかったか。 */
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

    /** 今のパッチから、別のパッチを作った時に呼ぶ。元と新しいパッチの ID を渡す。 */
    var onCopied: (String, String) -> Unit = { _, _ -> }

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

    // つまみを動かすたびに JSON を読み直さないように、音の設定が変わった時だけ計算する。
    private val sound by derivedStateOf(referentialEqualityPolicy()) { patch.sound }

    /** 今のパッチの色。つまみを動かしただけの時は変わらない。 */
    val color by derivedStateOf { patch.color }

    /** 今のパッチのキー、進行、リズム。 */
    val theory by derivedStateOf { Theory.from(sound) }

    /** 保存してある方のキー、進行、リズム。段を並べ直す時に、もとの音の並びを取り出すのに使う。 */
    val savedTheory by derivedStateOf { saved?.let { Theory.from(it.sound) } ?: theory }

    /** 今のパッチの音色とエフェクト。 */
    val timbre by derivedStateOf { Timbre.from(sound) }

    /** 保存してある方の音色。元の値を見せるのに使う。 */
    val savedTimbre by derivedStateOf { saved?.let { Timbre.from(it.sound) } ?: timbre }

    /** 今のパッチに入っている、録った音やファイルの音。 */
    val samples by derivedStateOf { samplesOf(sound) }

    /** 1 つだけ聴いているパート。パッチには保存しない。 */
    var solo by mutableStateOf<TimbrePart?>(null)
        private set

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

    /** キー、進行、リズムを変える。音声側が受け取らなければ、何も変えない。 */
    fun editTheory(change: (Theory) -> Theory) {
        val next = change(theory)
        if (next == theory) return
        if (editSound(next.applyTo(patch.sound))) saveLastState()
    }

    /** 音色を変える。スライダーを動かしている間は [saveLastState] を呼ばず、離した時に呼ぶ。 */
    fun editTimbre(item: TimbreItem, value: Float) {
        if (value != timbre[item]) editSound(Timbre.edit(patch.sound, item, value))
    }

    /** つなぐ画面に出す送り先のまとまり。サンプルは、使っている時だけ出す。 */
    val sections by derivedStateOf {
        val usesSamples = samples.any { it != null } || connections.keys.any { it.destination.section == Section.SAMPLES }
        if (usesSamples) Section.entries else Section.entries - Section.SAMPLES
    }

    /** 録った音やファイルの音を入れる。 */
    fun setSample(slot: Int, sample: Sample, shape: SampleShape) {
        if (editSound(withSample(patch.sound, slot, sample, shape))) saveLastState()
    }

    fun setSample(slot: Int, sample: BuiltInSample) {
        if (editSound(sample.addTo(patch.sound, slot))) saveLastState()
    }

    fun setSampleMode(slot: Int, mode: SampleMode) {
        if (editSound(withSampleMode(patch.sound, slot, mode))) saveLastState()
    }

    fun removeSample(slot: Int) {
        if (editSound(withoutSample(patch.sound, slot))) saveLastState()
    }

    /** 今のパッチと、保存してある全部のパッチが使う音の名前。読めないパッチがあれば null。 */
    fun usedSamples(): Set<String>? = library.usedSamples()?.plus(patch.sampleNames)

    fun soloOnly(part: TimbrePart?) {
        if (part == solo) return
        solo = part
        output.setSolo(part)
    }

    private fun editSound(edited: String): Boolean {
        // 元の値に戻した時は、項目を書き足した跡も残さず、「変更あり」を消す。
        val original = saved?.sound?.takeIf {
            Timbre.from(edited) == savedTimbre && Theory.from(edited) == savedTheory && samplesOf(edited) == samplesOf(it)
        }
        val sound = original ?: edited
        if (!output.editSound(sound)) return false
        patch = patch.copy(sound = sound)
        return true
    }

    fun setMacroPosition(index: Int, position: Float) {
        patch = patch.copy(macros = patch.macros.mapIndexed { i, m -> if (i == index) m.copy(position = position) else m })
    }

    /** BGM の間に預かっている、編集中の曲。 */
    private class Home(val patch: Patch, val id: String?, val saved: Patch?)

    private var home: Home? = null

    /** ここから [endVisit] までは、ほかの曲を鳴らしても、前回の状態として残さない。途中で終わっても、編集中の曲に戻れる。 */
    fun beginVisit() {
        if (home != null) return
        soloOnly(null)
        saveLastState()
        home = Home(patch, currentId, saved)
    }

    fun visit(id: String): Boolean = home != null && play(id)

    /** 今の曲を、頭から鳴らし直す。 */
    fun restart(): Boolean = output.setSound(patch.sound)

    /** 預かっていた曲に、保存していない変更も含めて戻す。曲を替えたら true。 */
    fun endVisit(): Boolean {
        val kept = home ?: return false
        home = null
        if (!output.setSound(kept.patch.sound)) return false
        currentId = kept.id
        saved = kept.saved
        show(kept.patch)
        return true
    }

    fun saveLastState() {
        if (home != null) return
        lastState.patch = patch.toJson()
        lastState.entryId = currentId
        lastState.isModified = isModified
    }

    /** 別のパッチに切り替える。今の変更は捨てる。 */
    fun select(id: String): Boolean = play(id).also { if (it) saveLastState() }

    private fun play(id: String): Boolean {
        val next = library.load(id) ?: return false
        if (!output.setSound(next.sound)) return false
        soloOnly(null)
        currentId = id
        saved = next
        show(next)
        return true
    }

    /** 曲が届いた後に、一覧を読み直す。鳴っている曲は変えない。 */
    fun refreshEntries() {
        entries = library.entries()
    }

    fun infoOf(song: String) = library.infoOf(song)

    fun saveAs(name: String): Boolean {
        val named = patch.copy(name = name)
        val id = library.add(named) ?: return false
        onCopied(currentId.orEmpty(), id)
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
            // 色のない版で変更したパッチは、元のパッチの色を引き継ぐ。
            original?.withPositionsOf(stored)
                ?: stored.copy(color = stored.color ?: lastState.entryId?.let(library::load)?.color)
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

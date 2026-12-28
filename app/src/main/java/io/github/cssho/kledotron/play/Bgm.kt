package io.github.cssho.kledotron.play

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.show.Picture

/** 曲を替える前に、今の曲をどう終えるか。順番は Rust 側の `Leave` と合わせる。 */
enum class Leave { STAY, AT_LAP_END, NOW, PASS }

/** 前の曲と次の曲の、つなぎ方。順番は Rust 側の `Join` と合わせる。 */
enum class Join { FADE, FILTER, ECHO }

/** 音声側への頼みごと。テストで差し替える。 */
interface BgmOutput {
    fun leave(how: Leave)

    fun joinBy(join: Join)

    /** [leave] で頼んだ曲が、消え終わったか。 */
    fun hasLeft(): Boolean

    /** どの曲にも使う時間変化。null なら、曲ごとの設定に従う。 */
    fun useVariation(level: Int?)
}

/** BGM の決めごと。始めた時のものを、終えるまで使う。 */
data class BgmPlan(
    /** 流す曲の ID。一覧と同じ順に並べる。 */
    val songs: List<String>,
    /** 曲を替える間隔。0 なら替えない。 */
    val minutes: Int,
    val shuffles: Boolean,
    val variation: Int?,
    val join: Join = Join.FADE,
    /** 始める時の絵。 */
    val picture: Picture = Picture.ORBIT,
    /** 曲と一緒に、絵も替えるか。 */
    val changesPicture: Boolean = false,
)

/**
 * 決めた曲を順に流す。編集中の曲は預かっておき、終えたら元に戻す。
 *
 * 前の曲が消えてから次の曲に替えるので、つながりの違う 2 曲が混ざらない。
 */
class Bgm(private val patches: PatchHolder, private val output: BgmOutput, private val queue: BgmQueue = BgmQueue()) {
    private var plan by mutableStateOf<BgmPlan?>(null)
    val isOn get() = plan != null

    /** 曲を替えない設定か。 */
    val staysOnSong get() = plan?.minutes == 0

    /** 次の曲までの残り。 */
    var remainingMillis by mutableLongStateOf(0)
        private set

    /** 次の曲に替わる途中か。 */
    var isChanging by mutableStateOf(false)
        private set

    /** 今の絵。 */
    var picture by mutableStateOf(Picture.ORBIT)
        private set
    private var upcoming: String? = null

    /** 今の曲を消して一息おいてから、1 曲目を頭から始める。 */
    fun start(plan: BgmPlan) {
        if (isOn || plan.songs.isEmpty()) return
        this.plan = plan
        picture = plan.picture
        patches.beginVisit()
        output.useVariation(plan.variation)
        output.joinBy(plan.join)
        restartTimer()
        val current = patches.currentId?.takeIf { it in plan.songs }
        queue.start(current)
        output.leave(Leave.PASS)
        val first = if (staysOnSong && current != null) null else queue.next(plan.songs, current, plan.shuffles)
        // 曲を替えない時は、編集中の曲を、そのまま頭から流す。
        val hasStarted = if (first == null || first == current) patches.restart() else patches.visit(first)
        if (!hasStarted) output.leave(Leave.STAY)
    }

    /** 終えて、始める前の曲を、頭から鳴らす。 */
    fun stop() {
        if (!isOn) return
        plan = null
        isChanging = false
        output.useVariation(null)
        output.leave(Leave.PASS)
        if (!patches.endVisit()) output.leave(Leave.STAY)
    }

    /** 待たずに次の曲へ替える。 */
    fun skip(isSounding: Boolean) {
        if (!isOn) return
        if (!isChanging && !choose()) return
        if (isSounding) output.leave(Leave.NOW) else arrive()
    }

    /** 鳴っている間、くり返し呼ぶ。 */
    fun tick(passedMillis: Long) {
        val plan = plan ?: return
        if (isChanging) {
            if (output.hasLeft()) arrive()
            return
        }
        if (plan.minutes == 0) return
        remainingMillis = (remainingMillis - passedMillis).coerceAtLeast(0)
        if (remainingMillis == 0L) {
            if (choose()) output.leave(Leave.AT_LAP_END) else stayOnSong()
        }
    }

    /** 替える先があれば選ぶ。 */
    private fun choose(): Boolean {
        val plan = plan ?: return false
        val next = queue.next(plan.songs, patches.currentId, plan.shuffles)
        if (next == null || next == patches.currentId) return false
        upcoming = next
        isChanging = true
        return true
    }

    private fun arrive() {
        // 読めない曲なら、今の曲のまま続ける。
        upcoming?.let(patches::visit)
        upcoming = null
        isChanging = false
        changePicture()
        restartTimer()
        output.leave(Leave.STAY)
    }

    /** 替える曲がない時も、絵は替える。 */
    private fun stayOnSong() {
        changePicture()
        restartTimer()
    }

    private fun changePicture() {
        if (plan?.changesPicture == true) picture = (Picture.entries - picture).random()
    }

    private fun restartTimer() {
        remainingMillis = (plan?.minutes ?: 0) * 60_000L
    }
}

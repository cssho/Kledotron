package io.github.cssho.kledotron.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Section
import kotlin.math.abs

/** 線を引いてつないだ時の、最初の量。動きが聞き取れて、効きすぎない強さ。 */
private const val FIRST_AMOUNT = 0.5f

/** 送り先を選ぶ前に、ひとまずつなぐ所。どの曲でも変化が分かりやすいものにする。 */
fun firstDestination(section: Section): Destination = when (section) {
    Section.GLOBAL -> Destination.REVERB_DEPTH
    else -> Destination.entries.first { it.section == section && it.label == Destination.PAD_BRIGHTNESS.label }
}

/**
 * プレイ画面で、ソースとパートをつなぐ操作の途中の状態。
 *
 * ソースを選ぶと [sourceId] が入り、パートまで選ぶと [section] も入る。
 */
class Wiring(private val holder: PatchHolder) {
    var sourceId by mutableStateOf<String?>(null)
        private set
    var section by mutableStateOf<Section?>(null)
        private set
    /** 量を変えている送り先。 */
    var destination by mutableStateOf<Destination?>(null)
        private set

    /** 引いている線の先。ラインを描く範囲の左上から数える。 */
    var pointer by mutableStateOf<Offset?>(null)
        private set
    /** ここで離すとつながるパート。 */
    var target by mutableStateOf<Section?>(null)
        private set
    /** 回しているつまみ。どこに効いているかを見せる。 */
    var heldId by mutableStateOf<String?>(null)

    /** 線を引いた時に作り、まだ手を加えていない接続。効き方を選び直したら、増やさずに移す。 */
    private var fresh: Route? = null

    val isOpen get() = sourceId != null
    /** 線を明るく見せるソース。 */
    val focusId get() = sourceId ?: heldId

    /** もう一度選ぶと、選ぶのをやめる。 */
    fun select(id: String) = if (sourceId == id && section == null) close() else choose(id)

    private fun choose(id: String) {
        sourceId = id
        section = null
        destination = null
        fresh = null
    }

    fun close() {
        sourceId = null
        section = null
        destination = null
        fresh = null
        pointer = null
        target = null
    }

    fun startDrag(id: String, at: Offset) {
        choose(id)
        pointer = at
    }

    fun dragTo(at: Offset, ports: Map<Section, Rect>, reach: Float) {
        pointer = at
        target = portNear(at, ports, reach)
    }

    /** パートの上で離せばつなぐ。外れた所なら、何もしなかったことにする。 */
    fun endDrag() {
        val chosen = target
        pointer = null
        target = null
        if (chosen == null) close() else open(chosen)
    }

    /** 選んでいるソースと [to] のつながりを開く。まだなければ、つなぐ。 */
    fun open(to: Section) {
        val id = sourceId ?: return
        section = to
        fresh = null
        val connected = holder.connections.keys.firstOrNull { it.sourceId == id && it.destination.section == to }
        if (connected != null) {
            destination = connected.destination
        } else {
            connect(firstDestination(to))
        }
    }

    fun open(link: Link) {
        choose(link.sourceId)
        open(link.section)
    }

    /** 効き方を選ぶ。つながっていなければ、つなぐ。 */
    fun pick(next: Destination) {
        val id = sourceId ?: return
        if (Route(id, next) in holder.connections) {
            destination = next
            return
        }
        val before = fresh
        connect(next)
        if (before != null) holder.disconnect(before)
    }

    private fun connect(to: Destination) {
        val route = Route(sourceId ?: return, to)
        holder.connect(route, FIRST_AMOUNT)
        holder.saveLastState()
        destination = to
        fresh = route
    }

    fun setAmount(amount: Float) {
        fresh = null
        holder.connect(Route(sourceId ?: return, destination ?: return), amount)
    }

    fun disconnect() {
        val id = sourceId ?: return
        holder.disconnect(Route(id, destination ?: return))
        fresh = null
        // 同じパートの別の効き方が残っていれば、続けて見せる。
        destination = holder.connections.keys.firstOrNull { it.sourceId == id && it.destination.section == section }?.destination
        if (destination == null) section = null
    }
}

/** 指が隠れるので、受け口から少しずれていても受け付ける。 */
fun portNear(at: Offset, ports: Map<Section, Rect>, reach: Float): Section? = ports.entries
    .filter { (_, port) -> at.y > port.top - reach * 2 && at.y < port.bottom + reach }
    .minByOrNull { (_, port) -> abs(at.x - port.center.x) - port.width / 2 }
    ?.takeIf { (_, port) -> at.x > port.left - reach && at.x < port.right + reach }
    ?.key

/** 押した所の近くを通っている線。 */
fun linkNear(at: Offset, routes: List<LineRoute>, reach: Float): Link? = routes
    .map { route -> route.link to route.points.zipWithNext().minOf { (a, b) -> distance(at, a, b) } }
    .minByOrNull { it.second }
    ?.takeIf { it.second <= reach }
    ?.first

private fun distance(at: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (at - a).getDistance()
    val share = (((at.x - a.x) * along.x + (at.y - a.y) * along.y) / length).coerceIn(0f, 1f)
    return (at - a - along * share).getDistance()
}

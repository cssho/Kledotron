package io.github.cssho.kledotron.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.Section

/** ラインが通る部品。 */
sealed interface Part {
    /** ラインを描く範囲。ほかの部品の位置は、ここの左上から数える。 */
    data object Surface : Part

    /** ソースが並ぶ、スクロールする範囲。 */
    data object SourceArea : Part

    data class Dial(val sourceId: String) : Part

    data class Cell(val sourceId: String) : Part

    data class Port(val section: Section) : Part

    data object Title : Part

    data object TabRow : Part

    data class SectionTab(val section: Section) : Part

    data object DestinationArea : Part

    data class Item(val destination: Destination) : Part
}

/** ラインを引くために、画面に出ている部品の位置を集める。 */
class Anchors {
    private val places = mutableStateMapOf<Part, Rect>()

    operator fun get(part: Part): Rect? {
        val origin = places[Part.Surface] ?: return null
        return places[part]?.translate(-origin.topLeft)
    }

    fun set(part: Part, place: Rect) {
        if (places[part] != place) places[part] = place
    }

    fun remove(part: Part) {
        places.remove(part)
    }
}

/** この部品の位置を [anchors] に伝える。画面から消えたら取り除く。 */
@Composable
fun Modifier.anchor(anchors: Anchors, part: Part): Modifier {
    DisposableEffect(anchors, part) { onDispose { anchors.remove(part) } }
    return onGloballyPositioned { anchors.set(part, Rect(it.positionInRoot(), it.size.toSize())) }
}

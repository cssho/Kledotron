package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.ui.TextAction

/** 初めて開いた時に、順に見せる操作。 */
private enum class GuideStep(@param:StringRes val title: Int, @param:StringRes val text: Int) {
    TRACE(R.string.guide_trace, R.string.guide_trace_text),
    PART(R.string.guide_part, R.string.guide_part_text),
    WIRE(R.string.guide_wire, R.string.guide_wire_text),
    SONG(R.string.guide_song, R.string.guide_song_text),
}

private val FrameMargin = 8.dp

/** 案内の枠で囲む部品の、画面の上での位置。並びは画面の形や文字の大きさで変わるので、実際に置かれた所を使う。 */
class GuidePlaces {
    var song by mutableStateOf<Rect?>(null)
    var parts by mutableStateOf<Rect?>(null)
    /** つまみからセンサーまで。見えている範囲だけ。 */
    var controls by mutableStateOf<Rect?>(null)
}

/**
 * 操作する所を枠で囲み、できることを 1 つずつ説明する。
 *
 * 枠の中は隠さないので、読みながらその場で試せる。
 *
 * @param picture なぞれる範囲。
 */
@Composable
fun BoxWithConstraintsScope.Guide(places: GuidePlaces, picture: DpRect, onEnd: () -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = GuideStep.entries[index]
    val density = LocalDensity.current
    val target = when (step) {
        GuideStep.TRACE -> null
        GuideStep.PART -> places.parts
        GuideStep.WIRE -> places.controls
        GuideStep.SONG -> places.song
    }
    val place = if (target == null) picture else with(density) {
        target.inflate(FrameMargin.toPx()).run { DpRect(this.left.toDp(), this.top.toDp(), this.right.toDp(), this.bottom.toDp()) }
    }
    // 画面の端に近い物でも、枠の線が欠けないようにする。
    val left = place.left.coerceAtLeast(2.dp)
    val top = place.top.coerceAtLeast(2.dp)
    val right = place.right.coerceAtMost(maxWidth - 2.dp)
    val bottom = place.bottom.coerceAtMost(maxHeight - 2.dp)
    val motion = tween<Dp>(250)
    val x by animateDpAsState(left, motion, label = "x")
    val y by animateDpAsState(top, motion, label = "y")
    val width by animateDpAsState((right - left).coerceAtLeast(0.dp), motion, label = "width")
    val height by animateDpAsState((bottom - top).coerceAtLeast(0.dp), motion, label = "height")
    Box(Modifier.offset { IntOffset(x.roundToPx(), y.roundToPx()) }.size(width, height).border(2.dp, Color.White, ItemShape))

    Box(Modifier.offset(picture.left, picture.top).size(picture.width, picture.height.coerceAtLeast(0.dp)), Alignment.Center) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 340.dp)
                .clip(ItemShape)
                .background(Panel.copy(alpha = 0.94f))
                .border(1.dp, QuietLine, ItemShape)
                .pointerInput(Unit) { detectTapGestures {} }
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp),
            Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(step.title), color = Color.White, style = MaterialTheme.typography.titleMedium)
            // 文字が大きくて収まらない時は、文だけを送る。ボタンは隠さない。
            Text(
                stringResource(step.text),
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                color = QuietText,
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1} / ${GuideStep.entries.size}", Modifier.weight(1f), color = QuietText, style = MaterialTheme.typography.labelMedium)
                val isLast = index == GuideStep.entries.lastIndex
                if (!isLast) TextAction(onEnd) { Text(stringResource(R.string.guide_skip)) }
                TextAction({ if (isLast) onEnd() else index++ }) { Text(stringResource(if (isLast) R.string.guide_done else R.string.guide_next)) }
            }
        }
    }
}

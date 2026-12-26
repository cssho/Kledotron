package io.github.cssho.kledotron.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.source.TouchSource

/**
 * 左下を (0, 0)、右上を (1, 1) とするパッド。最初に触れた指だけを追う。
 *
 * @param animationFrame 進むたびに、背景のグリッドを今の拍に合わせて描き直す。
 */
@Composable
fun XyPad(xSource: TouchSource, ySource: TouchSource, animationFrame: LongState, modifier: Modifier = Modifier) {
    val clock = remember { BarClock() }
    val description = stringResource(R.string.xy_pad)

    GlowCanvas(
        changes = {
            animationFrame.longValue
            xSource.position
            ySource.position
        },
        modifier
            .clip(ItemShape)
            .border(1.dp, UserColor.copy(alpha = 0.6f), ItemShape)
            .semantics { contentDescription = description }
            .pointerInput(xSource, ySource) {
                fun moveTo(position: Offset) {
                    xSource.moveTo(position.x / size.width)
                    ySource.moveTo(1f - position.y / size.height)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    moveTo(down.position)
                    drag(down.id) {
                        moveTo(it.position)
                        it.consume()
                    }
                }
            },
    ) {
        // Android 12 では 1 フレームに 2 回描くが、時刻が同じなら進まない。
        val now = animationFrame.longValue
        if (now != 0L) clock.advance(now, NativeEngine.barPosition(), NativeEngine.stepsPerSecond())
        beatGrid(clock.position)

        val size = scope.size
        val point = Offset(xSource.position * size.width, (1f - ySource.position) * size.height)
        line(Offset(point.x, 0f), Offset(point.x, size.height), UserColor, 0.45f, 1.dp)
        line(Offset(0f, point.y), Offset(size.width, point.y), UserColor, 0.45f, 1.dp)
        dot(point, with(scope) { 7.dp.toPx() }, UserColor)
    }
}

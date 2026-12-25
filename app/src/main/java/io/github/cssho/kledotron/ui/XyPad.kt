package io.github.cssho.kledotron.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.source.TouchSource

/** 左下を (0, 0)、右上を (1, 1) とするパッド。最初に触れた指だけを追う。 */
@Composable
fun XyPad(xSource: TouchSource, ySource: TouchSource, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.xy_pad)
    val shape = RoundedCornerShape(12.dp)

    Canvas(
        modifier
            .clip(shape)
            .border(1.dp, UserColor.copy(alpha = 0.6f), shape)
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
        val point = Offset(xSource.position * size.width, (1f - ySource.position) * size.height)
        val line = UserColor.copy(alpha = 0.35f)
        drawLine(line, Offset(point.x, 0f), Offset(point.x, size.height), 1.dp.toPx())
        drawLine(line, Offset(0f, point.y), Offset(size.width, point.y), 1.dp.toPx())
        drawCircle(UserColor, 8.dp.toPx(), point)
    }
}

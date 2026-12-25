package io.github.cssho.kledotron.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R

/** 左下を (0, 0)、右上を (1, 1) とするパッド。最初に触れた指だけを追う。 */
@Composable
fun XyPad(onMove: (x: Float, y: Float) -> Unit, modifier: Modifier = Modifier) {
    var x by rememberSaveable { mutableStateOf(0.5f) }
    var y by rememberSaveable { mutableStateOf(0.5f) }
    val description = stringResource(R.string.xy_pad)
    val shape = RoundedCornerShape(12.dp)

    Canvas(
        modifier
            .clip(shape)
            .border(1.dp, UserColor.copy(alpha = 0.6f), shape)
            .semantics { contentDescription = description }
            .pointerInput(onMove) {
                fun moveTo(position: Offset) {
                    x = (position.x / size.width).coerceIn(0f, 1f)
                    y = (1f - position.y / size.height).coerceIn(0f, 1f)
                    onMove(x, y)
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
        val point = Offset(x * size.width, (1f - y) * size.height)
        val line = UserColor.copy(alpha = 0.35f)
        drawLine(line, Offset(point.x, 0f), Offset(point.x, size.height), 1.dp.toPx())
        drawLine(line, Offset(0f, point.y), Offset(size.width, point.y), 1.dp.toPx())
        drawCircle(UserColor, 8.dp.toPx(), point)
    }
}

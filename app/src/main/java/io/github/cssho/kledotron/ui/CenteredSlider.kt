package io.github.cssho.kledotron.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** つまみをこれより 0 に近づけたら、ぴったり 0 にする。 */
private const val SNAP_TO_ZERO = 0.04f
private val TrackColor = Color(0xFF3A3A3A)

/** -1〜+1 のスライダー。0 を中央に置き、そこからの向きと大きさを見せる。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CenteredSlider(
    value: Float,
    label: String,
    color: Color,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Slider(
        value = value,
        onValueChange = { onChange(if (abs(it) < SNAP_TO_ZERO) 0f else it) },
        onValueChangeFinished = onChangeFinished,
        valueRange = -1f..1f,
        colors = SliderDefaults.colors(thumbColor = color),
        track = { CenteredTrack(value, color) },
        modifier = modifier.semantics { contentDescription = label },
    )
}

@Composable
private fun CenteredTrack(value: Float, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val y = size.height / 2
        val center = Offset(size.width / 2, y)
        drawLine(TrackColor, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
        drawLine(color, center, Offset(size.width * (value + 1f) / 2, y), size.height)
        drawCircle(Color.Gray, 4.dp.toPx(), center)
    }
}

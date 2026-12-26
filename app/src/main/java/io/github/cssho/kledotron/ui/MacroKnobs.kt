package io.github.cssho.kledotron.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.MacroSource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val KnobSize = 72.dp
/** 端から端まで回すのに必要な、指の移動量。つまみより広く取り、細かく合わせられるようにする。 */
private val FullTurn = 260.dp
/** つまみの真上(-90 度)が真ん中。左右に 135 度ずつ回る。 */
private const val HALF_SWEEP = 135f
private const val TOP = -90f
private const val CENTER = 0.5f
/** 真ん中のそばでは、ぴったり真ん中に止める。 */
private const val SNAP = 0.02f
private val TrackColor = Color(0xFF3A3A3A)

/** パッチごとに名前と効き方が変わる、3 つのつまみ。 */
@Composable
fun MacroKnobs(macros: List<MacroSource>, holder: PatchHolder, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth()) {
        macros.forEachIndexed { index, macro ->
            Knob(
                position = macro.position,
                label = macro.displayName,
                onChange = {
                    macro.moveTo(it)
                    holder.setMacroPosition(index, macro.position)
                },
                onChangeFinished = holder::saveLastState,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 上か右へなぞると増え、下か左へなぞると減る。2 回タップで真ん中に戻る。
 *
 * 名前や周りの余白も含めて、どこからなぞり始めてもよい。触っただけでは値は動かない。
 */
@Composable
private fun Knob(
    position: Float,
    label: String,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPosition by rememberUpdatedState(position)
    val change by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onChangeFinished)
    Column(
        modifier
            .pointerInput(Unit) {
                // 真ん中に止めている間も指の動きを数え、なぞり続ければ抜け出せるようにする。
                var dragged = CENTER
                detectDragGestures(
                    onDragStart = { dragged = currentPosition },
                    onDragEnd = { finish() },
                    onDragCancel = { finish() },
                ) { pointer, amount ->
                    pointer.consume()
                    dragged = (dragged + (amount.x - amount.y) / FullTurn.toPx()).coerceIn(0f, 1f)
                    change(if (abs(dragged - CENTER) < SNAP) CENTER else dragged)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        change(CENTER)
                        finish()
                    },
                )
            }
            .semantics(mergeDescendants = true) {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
                setProgress {
                    change(it)
                    finish()
                    true
                }
            },
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KnobDial(position)
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun KnobDial(position: Float) {
    Canvas(Modifier.size(KnobSize)) {
        val stroke = Stroke(5.dp.toPx(), cap = StrokeCap.Round)
        val inset = stroke.width / 2
        val topLeft = Offset(inset, inset)
        val arcSize = Size(size.width - stroke.width, size.height - stroke.width)
        val turn = (position - CENTER) * 2f * HALF_SWEEP
        drawArc(TrackColor, TOP - HALF_SWEEP, 2f * HALF_SWEEP, useCenter = false, topLeft, arcSize, style = stroke)
        if (turn != 0f) drawArc(UserColor, TOP, turn, useCenter = false, topLeft, arcSize, style = stroke)

        val angle = (TOP + turn) * PI.toFloat() / 180f
        val direction = Offset(cos(angle), sin(angle))
        val radius = size.minDimension / 2
        drawLine(UserColor, center + direction * (radius * 0.3f), center + direction * (radius * 0.7f), 4.dp.toPx(), StrokeCap.Round)
    }
}

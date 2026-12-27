package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.localName
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Source
import kotlin.math.roundToInt

/** パッチが付けた名前か、決まった名前。 */
val Source.displayName: String
    @Composable get() = customName?.let { localName(it, stringResource(R.string.language)) } ?: stringResource(label)

/** 円弧の長さの刻み。これより小さい変化は見えないので、描き直さない。 */
private const val METER_STEPS = 200

/** 円弧は下が開いた形で、左下から時計回りに伸びる。 */
const val DIAL_START = 135f
const val DIAL_SWEEP = 270f

/** 縦に並べたメーター。許可が必要なソースは、押すと許可を求める流れを始める。 */
@Composable
fun SourceMeter(
    source: Source,
    frame: LongState,
    diameter: Dp,
    anchors: Anchors,
    onEnable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val needsPermission = source.availability == Availability.NEEDS_PERMISSION
    Column(
        modifier
            .anchor(anchors, Part.Cell(source.id))
            .clickable(enabled = needsPermission, role = Role.Button, onClick = onEnable)
            .semantics(mergeDescendants = true) {},
        // 円弧の下の開いた所まで、名前を寄せる。
        verticalArrangement = Arrangement.spacedBy(-diameter * 0.12f, Alignment.Top),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MeterDial(source, frame, diameter, Modifier.anchor(anchors, Part.Dial(source.id)))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                source.displayName,
                color = source.textColor,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            StatusText(source, R.string.source_enable)
        }
    }
}

/** 横に並べたメーター。つながっている数も出す。 */
@Composable
fun SourceRow(source: Source, frame: LongState, connectionCount: Int, modifier: Modifier = Modifier) {
    Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        MeterDial(source, frame, 32.dp)
        Column {
            Text(source.displayName, color = source.textColor, style = MaterialTheme.typography.bodyMedium)
            StatusText(source, R.string.source_needs_permission)
            if (connectionCount > 0 && source.availability == Availability.ACTIVE) {
                Text(
                    pluralStringResource(R.plurals.connection_count, connectionCount, connectionCount),
                    color = source.origin.color,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

val Source.textColor get() = if (availability == Availability.ACTIVE) Color.White else QuietText

@Composable
fun StatusText(source: Source, @StringRes permissionText: Int) {
    val (text, color) = when (source.availability) {
        Availability.ACTIVE -> return
        Availability.WAITING -> R.string.source_waiting to QuietText
        Availability.UNAVAILABLE -> R.string.source_unavailable to QuietText
        Availability.NEEDS_PERMISSION -> permissionText to source.origin.color
    }
    Text(stringResource(text), color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
}

/** [frame] が進むたびに値を確かめ、見た目が変わる時だけ描き直す。 */
@Composable
fun MeterDial(source: Source, frame: LongState, diameter: Dp, modifier: Modifier = Modifier) {
    val isActive = source.availability == Availability.ACTIVE
    val level by remember(source) {
        derivedStateOf {
            frame.longValue
            (source.value * METER_STEPS).roundToInt()
        }
    }
    GlowCanvas(changes = { level }, modifier.size(diameter)) {
        val radius = scope.size.minDimension / 2 - with(scope) { 5.dp.toPx() }
        dialTrack(radius)
        if (isActive && level > 0) {
            val sweep = DIAL_SWEEP * level / METER_STEPS
            arc(scope.center, radius, DIAL_START, sweep, source.origin.color, 1f)
        }
    }
}

/** 円弧の目盛り。値がどこまで伸びるかを見せる。 */
fun GlowScope.dialTrack(radius: Float) = plain {
    val corner = center - Offset(radius, radius)
    val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
    drawArc(QuietLine, DIAL_START, DIAL_SWEEP, useCenter = false, corner, Size(radius * 2, radius * 2), style = stroke)
}

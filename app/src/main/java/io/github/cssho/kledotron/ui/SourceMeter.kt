package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Origin
import io.github.cssho.kledotron.source.Source
import kotlin.math.roundToInt

val EnvironmentColor = Color(0xFF00E5FF)
val UserColor = Color(0xFFFF9100)

/** シアンは環境由来の信号、オレンジはユーザーの操作。 */
val Origin.color get() = if (this == Origin.USER) UserColor else EnvironmentColor

/** パッチが付けた名前か、決まった名前。 */
val Source.displayName: String
    @Composable get() = customName ?: stringResource(label)

private val UnavailableColor = Color(0xFF757575)
private val TrackColor = Color(0xFF1E1E1E)

/** 棒の長さの刻み。これより小さい変化は見えないので、描き直さない。 */
private const val METER_STEPS = 400

/** 許可が必要なソースは、押すと許可を求める流れを始める。 */
@Composable
fun SourceMeter(source: Source, frame: LongState, onEnable: () -> Unit, modifier: Modifier = Modifier) {
    // 段の高さをそろえるため、ボタンを置かずにメーター全体を押せるようにする。
    val needsPermission = source.availability == Availability.NEEDS_PERMISSION
    SourceMeterContent(
        source,
        frame,
        permissionText = R.string.source_enable,
        modifier = modifier.clickable(enabled = needsPermission, role = Role.Button, onClick = onEnable),
    )
}

/**
 * [frame] が進むたびに値を確かめ、見た目が変わる時だけ棒を描き直す。
 *
 * @param connectionCount 0 より大きければ、つながっている数を表示する。
 */
@Composable
fun SourceMeterContent(
    source: Source,
    frame: LongState,
    @StringRes permissionText: Int,
    modifier: Modifier = Modifier,
    connectionCount: Int = 0,
) {
    val availability = source.availability
    val isActive = availability == Availability.ACTIVE
    val color = source.origin.color

    val level by remember(source) {
        derivedStateOf {
            frame.longValue
            (source.value * METER_STEPS).roundToInt()
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                source.displayName,
                color = if (isActive) Color.White else UnavailableColor,
                style = MaterialTheme.typography.bodyMedium,
            )
            when (availability) {
                Availability.ACTIVE -> if (connectionCount > 0) {
                    Text(
                        pluralStringResource(R.plurals.connection_count, connectionCount, connectionCount),
                        color = color,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Availability.WAITING -> StatusText(R.string.source_waiting, UnavailableColor)
                Availability.UNAVAILABLE -> StatusText(R.string.source_unavailable, UnavailableColor)
                Availability.NEEDS_PERMISSION -> StatusText(permissionText, color)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val corner = CornerRadius(size.height / 2)
            drawRoundRect(TrackColor, cornerRadius = corner)
            if (isActive) {
                val width = size.width * level / METER_STEPS
                drawRoundRect(color, size = Size(width, size.height), cornerRadius = corner)
            }
        }
    }
}

@Composable
private fun StatusText(text: Int, color: Color) {
    Text(stringResource(text), color = color, style = MaterialTheme.typography.bodySmall)
}

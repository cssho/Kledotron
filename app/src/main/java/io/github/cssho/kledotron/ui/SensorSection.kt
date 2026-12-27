package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry

/** センサーや端末の値が実際に動くかを確かめ、使わないものを切る。開いている間は、切ったものも動かして値を見せる。 */
@Composable
fun SensorSection(
    sources: SourceRegistry,
    settings: Settings,
    frame: LongState,
    isWide: Boolean,
    onEnable: (Source) -> Unit,
) {
    DisposableEffect(sources) {
        sources.startCheck()
        onDispose(sources::stopCheck)
    }
    EditorSection(stringResource(R.string.sensor_title)) {
        Text(stringResource(R.string.sensor_about), color = QuietText, style = MaterialTheme.typography.bodySmall)
        EvenRows(sources.switchable, if (isWide) 2 else 1) { _, source ->
            SensorRow(source, frame, { onEnable(source) }, Modifier.weight(1f)) { isUsed ->
                settings.setSourceUsed(source.id, isUsed)
                sources.setUsed(source, isUsed)
            }
        }
    }
}

@Composable
private fun SensorRow(
    source: Source,
    frame: LongState,
    onEnable: () -> Unit,
    modifier: Modifier,
    onChange: (Boolean) -> Unit,
) {
    val hasReacted by remember(source) {
        derivedStateOf {
            frame.longValue
            source.hasReacted
        }
    }
    Row(
        modifier.toggleable(source.isUsed, role = Role.Switch, onValueChange = onChange).padding(end = 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        MeterDial(source, frame, 40.dp)
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(source.displayName, color = source.textColor, style = MaterialTheme.typography.bodyMedium)
                if (source.availability == Availability.ACTIVE) {
                    Text(
                        stringResource(if (hasReacted) R.string.sensor_reacted else R.string.sensor_not_yet),
                        color = if (hasReacted) source.origin.color else QuietText,
                        style = MaterialTheme.typography.labelMedium,
                    )
                } else {
                    StatusText(source, R.string.source_needs_permission)
                }
            }
            if (source.availability == Availability.NEEDS_PERMISSION) {
                TextButton(onEnable) { Text(stringResource(R.string.source_enable)) }
            } else {
                val isMissing = source.availability == Availability.UNAVAILABLE
                val hint = if (isMissing) R.string.hint_missing else hintOf(source.id)
                Text(stringResource(hint), color = QuietText, style = MaterialTheme.typography.bodySmall)
            }
        }
        Switch(source.isUsed, onCheckedChange = null)
    }
}

/** 値を動かして確かめる方法。 */
@StringRes
private fun hintOf(id: String) = when (id) {
    "tilt_side" -> R.string.hint_tilt_side
    "tilt_forward" -> R.string.hint_tilt_forward
    "shake" -> R.string.hint_shake
    "spin" -> R.string.hint_spin
    "light" -> R.string.hint_light
    "proximity" -> R.string.hint_proximity
    "pressure" -> R.string.hint_pressure
    "magnetic" -> R.string.hint_magnetic
    "wifi_signal" -> R.string.hint_wifi_signal
    "traffic" -> R.string.hint_traffic
    "mic_level" -> R.string.hint_mic_level
    "mic_tone" -> R.string.hint_mic_tone
    else -> R.string.hint_wait
}

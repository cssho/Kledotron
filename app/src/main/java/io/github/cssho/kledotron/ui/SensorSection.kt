package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
        val use = { source: Source, isUsed: Boolean ->
            settings.setSourceUsed(source.id, isUsed)
            sources.setUsed(source, isUsed)
        }
        val (missing, usable) = sources.switchable.partition { it.availability == Availability.UNAVAILABLE }
        EvenRows(usable, if (isWide) 2 else 1, columnGap = 32.dp) { _, source ->
            SensorRow(source, frame, { onEnable(source) }, Modifier.weight(1f)) { use(source, it) }
        }
        if (missing.isNotEmpty()) MissingRow(missing) { isUsed -> for (source in missing) use(source, isUsed) }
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
        modifier.toggleable(source.isUsed, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        MeterDial(source, frame, 40.dp)
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(source.displayName, color = source.textColor, style = MaterialTheme.typography.bodyMedium)
                if (source.availability == Availability.ACTIVE && hasReacted) {
                    Text(
                        stringResource(R.string.sensor_reacted),
                        color = source.origin.color,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(stringResource(hintOf(source.id)), color = QuietText, style = MaterialTheme.typography.bodySmall)
        }
        // 使わないものは画面から隠せるように、許可がなくてもスイッチは残す。
        if (source.isUsed && source.availability == Availability.NEEDS_PERMISSION) {
            FrameButton(onEnable, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(stringResource(R.string.source_enable), maxLines = 1)
            }
        }
        Switch(source.isUsed, onCheckedChange = null)
    }
}

/** この端末で値を取れないもの。1 つにまとめて、画面に出すかどうかだけを選ぶ。 */
@Composable
private fun MissingRow(sources: List<Source>, onChange: (Boolean) -> Unit) {
    val isUsed = sources.any { it.isUsed }
    Row(
        Modifier.toggleable(isUsed, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.sensor_missing), color = QuietText, style = MaterialTheme.typography.bodyMedium)
            val names = sources.map { it.displayName }.joinToString(stringResource(R.string.list_separator))
            Text(names, color = QuietText, style = MaterialTheme.typography.bodySmall)
        }
        Switch(isUsed, onCheckedChange = null)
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

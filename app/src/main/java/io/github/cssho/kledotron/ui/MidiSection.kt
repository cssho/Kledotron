package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.midi.MidiOutput

/** 鳴っている音の、MIDI での送り先。 */
@Composable
fun MidiSection(midi: MidiOutput) {
    EditorSection(stringResource(R.string.midi_title)) {
        if (midi.destinations.isEmpty()) Hint(stringResource(R.string.midi_no_device))
        for (destination in midi.destinations) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(destination.isOn, role = Role.Switch) { midi.setOn(destination.name, it) },
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(destination.name, color = Color.White)
                    if (destination.isFailed) Hint(stringResource(R.string.midi_failed))
                }
                Switch(destination.isOn, onCheckedChange = null)
            }
        }
        Hint(stringResource(if (midi.isUsedByApp) R.string.midi_app_connected else R.string.midi_app_waiting))
    }
}

@Composable
internal fun Hint(text: String) = Text(text, color = QuietText, style = MaterialTheme.typography.bodySmall)

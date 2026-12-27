package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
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

/** 演奏の続け方。 */
@Composable
fun PlaybackSection(continuesAway: Boolean, onChange: (Boolean) -> Unit) {
    EditorSection(stringResource(R.string.playback_title)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(continuesAway, role = Role.Switch, onValueChange = onChange),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.playback_away), color = Color.White)
                Hint(stringResource(R.string.playback_away_hint))
            }
            Switch(continuesAway, onCheckedChange = null)
        }
    }
}

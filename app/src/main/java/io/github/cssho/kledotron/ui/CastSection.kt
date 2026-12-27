package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.KledotronApp
import io.github.cssho.kledotron.R

/** 演奏中の音を鳴らす、Cast 機器の選択。 */
@Composable
fun CastSection() {
    val caster = (LocalContext.current.applicationContext as KledotronApp).caster
    DisposableEffect(caster) {
        caster.look()
        onDispose(caster::stopLooking)
    }
    EditorSection(stringResource(R.string.cast_title)) {
        if (!caster.hasAsked) {
            OutlinedButton(caster::ask) { Text(stringResource(R.string.cast_look), color = Color.White) }
            Hint(stringResource(R.string.cast_look_hint))
            return@EditorSection
        }
        for (device in caster.devices) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(device.isOn, role = Role.Switch) { caster.setOn(device.id, it) },
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                Text(device.name, Modifier.weight(1f), Color.White)
                Switch(device.isOn, onCheckedChange = null)
            }
        }
        if (caster.hasFailed) Hint(stringResource(R.string.cast_failed))
        Hint(
            stringResource(
                when {
                    caster.isUnavailable -> R.string.cast_unavailable
                    caster.devices.isEmpty() -> R.string.cast_searching
                    else -> R.string.cast_delay
                },
            ),
        )
    }
}

package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.KledotronApp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.cast.Caster

/** 演奏中の音を鳴らす、Cast 機器の選択。 */
@Composable
fun CastSection() {
    val context = LocalContext.current
    val caster = (context.applicationContext as KledotronApp).caster
    val askPermission = rememberPermissionFlow(PermissionRequest.CAST, caster::ask)
    DisposableEffect(caster) {
        caster.look()
        onDispose(caster::stopLooking)
    }
    EditorSection(stringResource(R.string.cast_title)) {
        if (!caster.hasAsked) {
            OutlinedButton({ if (needsLocalNetwork(context)) askPermission() else caster.ask() }) { Text(stringResource(R.string.cast_look), color = Color.White) }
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
            if (device.isOn && caster.isOn) Volume(caster)
        }
        if (caster.isRejoining) Hint(stringResource(R.string.cast_rejoining, caster.deviceName.orEmpty()))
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

/** 機器の音量。指を離した時に送る。動かすたびに送ると、機器の画面と声の案内が追いつかない。 */
@Composable
private fun Volume(caster: Caster) {
    val label = stringResource(R.string.cast_volume)
    var held by remember { mutableStateOf<Float?>(null) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Hint(label)
        Slider(
            held ?: caster.volume,
            { held = it },
            Modifier.weight(1f).semantics { contentDescription = label },
            onValueChangeFinished = {
                held?.let(caster::changeVolume)
                held = null
            },
            colors = SliderDefaults.colors(UserColor, UserColor, inactiveTrackColor = QuietLine),
        )
    }
}

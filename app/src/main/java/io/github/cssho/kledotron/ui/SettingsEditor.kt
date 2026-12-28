package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.REST_CHOICES
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.FrameButton

/** 絵、演奏の続け方、センサー、MIDI と Cast の送り先。 */
@Composable
fun SettingsEditor(
    options: PictureOptions,
    sources: SourceRegistry,
    settings: Settings,
    midi: MidiOutput,
    playback: Playback,
    frame: LongState,
    onEnable: (Source) -> Unit,
    onGuide: () -> Unit,
) {
    EditorSection(stringResource(R.string.settings_picture)) {
        PictureChoice(options)
        Picker(
            stringResource(R.string.settings_rest),
            settings.restSeconds,
            REST_CHOICES,
            { if (it == 0) stringResource(R.string.settings_rest_never) else stringResource(R.string.unit_seconds, it.toString()) },
            settings::restAfter,
            Modifier.fillMaxWidth(),
        )
    }
    PlaybackSection(settings.continuesAway, playback::setContinuesAway)
    SensorSection(sources, settings, frame, isWide = false, onEnable)
    MidiSection(midi)
    CastSection()
    FrameButton(onGuide, Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_again)) }
}

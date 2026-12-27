package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry

/** センサー、演奏の続け方、MIDI と Cast の送り先を選ぶ画面。 */
@Composable
fun SettingsScreen(
    sources: SourceRegistry,
    settings: Settings,
    midi: MidiOutput,
    playback: Playback,
    frame: LongState,
    isWide: Boolean,
    onEnable: (Source) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), Arrangement.spacedBy(24.dp)) {
        PlaybackSection(settings.continuesAway, playback::setContinuesAway)
        SensorSection(sources, settings, frame, isWide, onEnable)
        MidiSection(midi)
        CastSection()
    }
}

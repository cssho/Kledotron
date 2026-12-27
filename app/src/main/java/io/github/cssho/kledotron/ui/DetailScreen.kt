package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.patch.Melody
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.SWINGS
import io.github.cssho.kledotron.patch.ScaleType
import io.github.cssho.kledotron.patch.TEMPOS
import io.github.cssho.kledotron.patch.Variation
import io.github.cssho.kledotron.patch.rootName
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import kotlin.math.roundToInt

/** 曲の骨組み(キー、進行、リズム)と音色を編集し、演奏の続け方と MIDI の送り先を選ぶ画面。 */
@Composable
fun DetailScreen(
    sources: SourceRegistry,
    holder: PatchHolder,
    settings: Settings,
    midi: MidiOutput,
    playback: Playback,
    studio: SampleStudio,
    samples: SampleStore,
    frame: LongState,
    isWide: Boolean,
    onEnable: (Source) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPlaying = playback.isPlaying
    val songStep = remember(isPlaying) {
        derivedStateOf {
            frame.longValue
            if (isPlaying) NativeEngine.songStep() else null
        }
    }
    val harmony = @Composable {
        KeyEditor(holder)
        ProgressionEditor(holder, settings, songStep)
    }
    val rhythm = @Composable {
        RhythmEditor(holder, songStep)
        PlaybackSection(settings.continuesAway, playback::setContinuesAway)
        MidiSection(midi)
        CastSection()
    }
    var part by rememberSaveable { mutableStateOf(DetailPart.SONG) }
    Column(modifier, Arrangement.spacedBy(16.dp)) {
        EvenRows(DetailPart.entries, DetailPart.entries.size) { _, choice ->
            ChoiceCell(stringResource(choice.label), choice == part, { part = choice }, Modifier.weight(1f))
        }
        val rest = Modifier.weight(1f)
        when (part) {
            DetailPart.SONG -> Song(isWide, harmony, rhythm, rest)
            DetailPart.TIMBRE -> ScrollingColumn(rest) { TimbreEditor(holder, sources, studio, samples, songStep, isWide, onEnable) }
            DetailPart.SENSORS -> ScrollingColumn(rest) {
                SensorSection(sources, settings, frame, isWide, onEnable)
            }
        }
    }
}

private enum class DetailPart(@param:StringRes val label: Int) {
    SONG(R.string.detail_song),
    TIMBRE(R.string.detail_timbre),
    SENSORS(R.string.detail_sensors),
}

@Composable
private fun Song(isWide: Boolean, harmony: @Composable () -> Unit, rhythm: @Composable () -> Unit, modifier: Modifier) {
    if (isWide) {
        Row(modifier, Arrangement.spacedBy(24.dp)) {
            ScrollingColumn(Modifier.weight(1f)) { harmony() }
            ScrollingColumn(Modifier.weight(1f)) { rhythm() }
        }
    } else {
        ScrollingColumn(modifier) {
            harmony()
            rhythm()
        }
    }
}

@Composable
private fun ScrollingColumn(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), Arrangement.spacedBy(24.dp)) { content() }
}

@Composable
private fun KeyEditor(holder: PatchHolder) {
    val theory = holder.theory
    EditorSection(stringResource(R.string.theory_key)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Picker(
                stringResource(R.string.key_root),
                theory.root,
                (0..11).toList(),
                { rootName(it, theory.scale) },
                { root -> holder.editTheory { it.copy(root = root) } },
                Modifier.weight(1f),
            )
            Picker(
                stringResource(R.string.key_scale),
                theory.scale,
                ScaleType.entries,
                { stringResource(it.label) },
                { scale -> holder.editTheory { it.copy(scale = scale) } },
                Modifier.weight(2f),
            )
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Stepper(
                stringResource(R.string.key_tempo),
                theory.tempo.roundToInt(),
                TEMPOS,
                { tempo -> holder.editTheory { it.copy(tempo = tempo.toFloat()) } },
                Modifier.weight(1f),
            )
            Stepper(
                stringResource(R.string.key_swing),
                (theory.swing * 100).roundToInt(),
                SWINGS,
                { swing -> holder.editTheory { it.copy(swing = swing / 100f) } },
                Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Picker(
                stringResource(R.string.key_melody),
                theory.melody,
                Melody.entries,
                { stringResource(it.label) },
                { melody -> holder.editTheory { it.copy(melody = melody) } },
                Modifier.weight(1f),
            )
            Picker(
                stringResource(R.string.key_variation),
                theory.variation,
                Variation.entries,
                { stringResource(it.label) },
                { variation -> holder.editTheory { it.copy(variation = variation) } },
                Modifier.weight(1f),
            )
        }
    }
}

@get:StringRes
private val ScaleType.label
    get() = when (this) {
        ScaleType.IONIAN -> R.string.scale_ionian
        ScaleType.DORIAN -> R.string.scale_dorian
        ScaleType.PHRYGIAN -> R.string.scale_phrygian
        ScaleType.LYDIAN -> R.string.scale_lydian
        ScaleType.MIXOLYDIAN -> R.string.scale_mixolydian
        ScaleType.AEOLIAN -> R.string.scale_aeolian
        ScaleType.HARMONIC_MINOR -> R.string.scale_harmonic_minor
        ScaleType.MELODIC_MINOR -> R.string.scale_melodic_minor
    }

@get:StringRes
private val Melody.label
    get() = when (this) {
        Melody.SAFE -> R.string.melody_safe
        Melody.SCALE -> R.string.melody_scale
        Melody.MIYAKO -> R.string.melody_miyako
    }

@get:StringRes
private val Variation.label
    get() = when (this) {
        Variation.OFF -> R.string.variation_off
        Variation.SLIGHT -> R.string.variation_slight
        Variation.WIDE -> R.string.variation_wide
    }

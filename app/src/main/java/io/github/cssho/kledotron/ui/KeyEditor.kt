package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.Melody
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.SWINGS
import io.github.cssho.kledotron.patch.ScaleType
import io.github.cssho.kledotron.patch.TEMPOS
import io.github.cssho.kledotron.patch.Variation
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.patch.rootName
import kotlin.math.roundToInt

/** キー、テンポ、メロディの音、時間変化。 */
@Composable
fun KeyEditor(holder: PatchHolder) {
    val theory = holder.theory
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
internal val Variation.label
    get() = when (this) {
        Variation.OFF -> R.string.variation_off
        Variation.SLIGHT -> R.string.variation_slight
        Variation.WIDE -> R.string.variation_wide
    }

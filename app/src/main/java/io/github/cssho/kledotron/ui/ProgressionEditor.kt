package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.patch.BEATS_PER_BAR
import io.github.cssho.kledotron.patch.CHORD_BEATS
import io.github.cssho.kledotron.patch.ChordStep
import io.github.cssho.kledotron.patch.MAX_CHORDS
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Quality
import io.github.cssho.kledotron.patch.Theory
import io.github.cssho.kledotron.patch.degreeName
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.patch.nameOf

private const val CHORD_COLUMNS = 4

/** スケールの音を重ねる数と、その呼び名。 */
private enum class Stack(val tones: Int, @param:StringRes val label: Int) {
    TRIAD(3, R.string.chord_triad),
    SEVENTH(4, R.string.chord_seventh),
    NINTH(5, R.string.chord_ninth),
}

/** ルートをずらす量と、その記号。 */
private val SHIFTS = listOf(-1 to "♭", 0 to "♮", 1 to "♯")

@Composable
fun ProgressionEditor(holder: PatchHolder, settings: Settings, songStep: State<Int?>) {
    val theory = holder.theory
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val index = selected.coerceAtMost(theory.chords.lastIndex)
    val chord = theory.chords[index]
    val sounding by remember { derivedStateOf { songStep.value?.let(holder.theory::chordIndexAt) } }
    val edit = { next: ChordStep -> holder.editTheory { it.with(index, next) } }

    EditorSection(stringResource(R.string.theory_progression)) {
        EvenRows(theory.chords, CHORD_COLUMNS) { i, item ->
            ChoiceCell(
                theory.nameOf(item),
                isSelected = i == index,
                onClick = { selected = i },
                Modifier.weight(1f),
                detail = item.lengthText(),
                isSounding = i == sounding,
            )
        }
        // コードの列に合わせて、すぐ下に並べる。横に置くと、追加するたびに動いてしまう。
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            val move = { to: Int ->
                holder.editTheory { it.copy(chords = it.chords.moved(index, to)) }
                selected = to
            }
            Action(Symbols.Left, R.string.chord_earlier, enabled = index > 0) { move(index - 1) }
            Action(Symbols.Right, R.string.chord_later, enabled = index < theory.chords.lastIndex) { move(index + 1) }
            Action(Symbols.Add, R.string.chord_add, enabled = theory.chords.size < MAX_CHORDS) {
                holder.editTheory { it.copy(chords = it.chords.take(index + 1) + chord + it.chords.drop(index + 1)) }
                selected = index + 1
            }
            Action(Symbols.Trash, R.string.chord_remove, enabled = theory.chords.size > 1) {
                holder.editTheory { it.copy(chords = it.chords.filterIndexed { i, _ -> i != index }) }
                selected = (index - 1).coerceAtLeast(0)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            val (bars, beats) = chord.beats / BEATS_PER_BAR to chord.beats % BEATS_PER_BAR
            Stepper(
                stringResource(R.string.chord_bars),
                bars,
                (if (beats == 0) 1 else 0)..(CHORD_BEATS.last - beats) / BEATS_PER_BAR,
                { edit(chord.copy(beats = it * BEATS_PER_BAR + beats)) },
                Modifier.weight(1f),
            )
            Stepper(
                stringResource(R.string.chord_beats),
                beats,
                (if (bars == 0) 1 else 0)..(if (chord.beats == CHORD_BEATS.last) 0 else BEATS_PER_BAR - 1),
                { edit(chord.copy(beats = bars * BEATS_PER_BAR + it)) },
                Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .toggleable(settings.showsOutsideChords, role = Role.Switch, onValueChange = settings::showOutsideChords),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.chord_outside), Modifier.weight(1f), Color.White)
                Switch(settings.showsOutsideChords, onCheckedChange = null)
            }
        }
        // 選択肢が増えてもスイッチが動かないように、スイッチより下に置く。
        DegreeChoices(theory, chord, edit)
        KindChoices(theory, chord, settings.showsOutsideChords, edit)
    }
}

@Composable
private fun ChordStep.lengthText(): String {
    val (bars, beats) = this.beats / BEATS_PER_BAR to this.beats % BEATS_PER_BAR
    return listOfNotNull(
        counted(bars, R.string.bars_one, R.string.bars_other).takeIf { bars > 0 },
        counted(beats, R.string.beats_one, R.string.beats_other).takeIf { beats > 0 },
    ).joinToString(" ")
}

@Composable
private fun DegreeChoices(theory: Theory, chord: ChordStep, onChange: (ChordStep) -> Unit) {
    EvenRows((1..7).toList(), columns = 7) { _, degree ->
        // 選んだら何のコードになるかを、名前で見せる。
        val candidate = chord.copy(degree = degree)
        ChoiceCell(
            degreeName(degree),
            isSelected = degree == chord.degree,
            onClick = { onChange(candidate) },
            Modifier.weight(1f),
            // 7 つ並べるので、幅を取らない記号で書く。
            detail = theory.nameOf(candidate.copy(tones = 3, quality = null)).replace("dim", "°").replace("aug", "+"),
        )
    }
}

/** スケールの外のコードをすでに使っている時は、スイッチを切っていても選択肢を見せる。 */
@Composable
private fun KindChoices(theory: Theory, chord: ChordStep, showsOutside: Boolean, onChange: (ChordStep) -> Unit) {
    EvenRows(Stack.entries, columns = 3) { _, stack ->
        ChoiceCell(
            stringResource(stack.label),
            isSelected = chord.quality == null && chord.tones == stack.tones,
            onClick = { onChange(chord.copy(tones = stack.tones, quality = null)) },
            Modifier.weight(1f),
            detail = theory.nameOf(chord.copy(tones = stack.tones, quality = null)),
        )
    }
    if (!showsOutside && !chord.isOutsideScale) return
    EvenRows(Quality.entries, columns = 5) { _, quality ->
        ChoiceCell(
            quality.label(),
            isSelected = chord.quality == quality,
            onClick = { onChange(chord.copy(quality = quality)) },
            Modifier.weight(1f),
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(stringResource(R.string.chord_shift), Modifier.weight(1f).padding(end = 4.dp), QuietText, style = MaterialTheme.typography.bodyMedium)
        for ((shift, symbol) in SHIFTS) {
            ChoiceCell(symbol, shift == chord.shift, { onChange(chord.copy(shift = shift)) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RowScope.Action(image: ImageVector, @StringRes label: Int, enabled: Boolean, onClick: () -> Unit) =
    TextAction(onClick, Modifier.weight(1f).heightIn(min = 48.dp), enabled) { Symbol(image, label) }

private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.BASS_DEGREES
import io.github.cssho.kledotron.patch.BassNote
import io.github.cssho.kledotron.patch.HOLD
import io.github.cssho.kledotron.patch.MAX_STEPS
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.REST
import io.github.cssho.kledotron.patch.Step
import io.github.cssho.kledotron.patch.Track
import io.github.cssho.kledotron.patch.euclidRotation
import io.github.cssho.kledotron.patch.hits
import io.github.cssho.kledotron.patch.rotated
import io.github.cssho.kledotron.patch.tapped
import io.github.cssho.kledotron.patch.withHits
import io.github.cssho.kledotron.patch.withLength

/** 一覧で、これより短い段だけの時も、この長さが入る幅で描く。 */
private const val LEAST_COLUMNS = 16
/** マスの塗りの濃さ。枠の線より目立たせない。 */
private const val CELL_FILL = 0.55f

@Composable
fun RhythmEditor(holder: PatchHolder, songStep: State<Int?>) {
    var track by rememberSaveable { mutableStateOf(Track.ARPEGGIO) }
    val samples = holder.samples
    val tracks = Track.entries.filter { item -> item.sampleSlot?.let { samples[it] != null } ?: true }
    if (track !in tracks) track = Track.ARPEGGIO
    EditorSection(stringResource(R.string.theory_rhythm)) {
        Column {
            val columns = tracks.maxOf { holder.theory.row(it).size }.coerceAtLeast(LEAST_COLUMNS)
            for (item in tracks) {
                TrackOverview(item, holder.theory.row(item), columns, item == track, songStep) { track = item }
            }
        }
        TrackEditor(track, holder, songStep)
    }
}

/** 段の全体。1 ステップの幅がどの段も同じなので、長さの違いが見て分かる。 */
@Composable
private fun TrackOverview(
    track: Track,
    row: List<Step>,
    columns: Int,
    isSelected: Boolean,
    songStep: State<Int?>,
    onClick: () -> Unit,
) {
    val current by remember(row) { derivedStateOf { songStep.value?.rem(row.size) } }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ItemShape)
            .border(1.dp, if (isSelected) UserColor else Color.Transparent, ItemShape)
            .selectable(isSelected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Text(
            stringResource(track.label),
            Modifier.width(76.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
            if (isSelected) Color.White else QuietText,
            maxLines = 1,
            style = MaterialTheme.typography.bodyMedium,
        )
        Canvas(Modifier.weight(1f).height(20.dp)) {
            val pitch = size.width / columns
            val cell = Size(pitch - 1.5.dp.toPx(), size.height)
            row.forEachIndexed { i, step ->
                val color = if (i == current) Color.White else stepColor(step)
                // 休みの所を通る時は、打つ所と見分けられるように細くする。
                val height = when (step) {
                    REST -> cell.height / 4
                    HOLD -> cell.height / 2
                    else -> cell.height
                }
                val top = (size.height - height) / 2
                drawRoundRect(color, Offset(i * pitch, top), cell.copy(height = height), CornerRadius(1.5.dp.toPx()))
            }
        }
    }
}

@Composable
fun TrackEditor(track: Track, holder: PatchHolder, songStep: State<Int?>) {
    val row = holder.theory.row(track)
    val original = holder.savedTheory.row(track)
    val edit = { change: (List<Step>) -> List<Step> -> holder.editTheory { it.with(track, change(it.row(track))) } }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Stepper(
            stringResource(R.string.rhythm_length),
            row.size,
            1..MAX_STEPS,
            { length -> edit { it.withLength(track, length, original) } },
            Modifier.weight(1f),
        )
        Stepper(
            stringResource(R.string.rhythm_hits),
            row.hits,
            0..row.size,
            { hits -> edit { it.withHits(track, hits, original) } },
            Modifier.weight(1f),
        )
        val rotation = row.euclidRotation()
        StepperFrame(
            stringResource(R.string.rhythm_rotation),
            // 手で変えた並びには、もとの位置がない。
            rotation?.toString() ?: stringResource(R.string.rhythm_by_hand),
            onLess = { edit { it.rotated(-1) } },
            onMore = { edit { it.rotated(1) } },
            Modifier.weight(1f),
        )
    }
    val current by remember(row) { derivedStateOf { songStep.value?.rem(row.size) } }
    var selected by rememberSaveable(track) { mutableIntStateOf(0) }
    val isBass = track == Track.BASS
    BoxWithConstraints {
        val columns = if (maxWidth < 480.dp) 8 else 16
        EvenRows(row, columns) { index, step ->
            StepCell(
                index,
                step,
                if (isBass) step.bassText else "",
                isCurrent = { index == current },
                isSelected = isBass && index == selected.coerceAtMost(row.lastIndex),
                Modifier.weight(1f),
            ) {
                if (isBass) selected = index else edit { it.tapped(track, index, original) }
            }
        }
    }
    if (isBass) {
        val index = selected.coerceAtMost(row.lastIndex)
        BassStepEditor(row[index]) { step -> edit { it.toMutableList().apply { set(index, step) } } }
    }
}

private enum class BassKind(@get:StringRes val label: Int) {
    REST(R.string.step_rest),
    HIT(R.string.step_normal),
    SLIDE(R.string.step_slide),
    HOLD(R.string.step_hold),
}

/** 選んだマスの、鳴らし方と高さ。 */
@Composable
private fun BassStepEditor(step: Step, onChange: (Step) -> Unit) {
    val note = BassNote.from(step)
    // 休みにしてから鳴らし直しても、高さを忘れない。
    var last by remember { mutableStateOf(BassNote(0)) }
    if (note != null) last = note
    val kind = when {
        step == HOLD -> BassKind.HOLD
        note == null -> BassKind.REST
        note.slides -> BassKind.SLIDE
        else -> BassKind.HIT
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Picker(
            stringResource(R.string.bass_step),
            kind,
            BassKind.entries,
            { stringResource(it.label) },
            {
                onChange(
                    when (it) {
                        BassKind.REST -> REST
                        BassKind.HOLD -> HOLD
                        else -> last.copy(slides = it == BassKind.SLIDE).step
                    },
                )
            },
            Modifier.weight(1f),
        )
        Stepper(
            stringResource(R.string.bass_degree),
            last.degree + 1,
            BASS_DEGREES.first + 1..BASS_DEGREES.last + 1,
            { onChange(last.copy(degree = it - 1).step) },
            Modifier.weight(1f),
        )
        Picker(
            stringResource(R.string.bass_shift),
            last.isFlat,
            listOf(false, true),
            { stringResource(if (it) R.string.bass_flat else R.string.bass_natural) },
            { onChange(last.copy(isFlat = it).step) },
            Modifier.weight(1f),
        )
    }
}

/** ルートを 1 と数える、音楽での度数の書き方。 */
private val Step.bassText: String
    get() {
        val note = BassNote.from(this) ?: return if (this == HOLD) "–" else ""
        return (if (note.slides) "↗" else "") + (if (note.isFlat) "♭" else "") + (note.degree + 1)
    }

@Composable
private fun StepCell(
    index: Int,
    step: Step,
    text: String,
    isCurrent: () -> Boolean,
    isSelected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val description = stringResource(R.string.rhythm_step, index + 1, stringResource(step.strengthLabel))
    val isSounding by remember(index) { derivedStateOf { isCurrent() } }
    Box(
        modifier
            .height(44.dp)
            .clip(ItemShape)
            .background(if (step == REST) Color.Transparent else stepColor(step).let { it.copy(alpha = it.alpha * CELL_FILL) })
            // 休みの所でも数えやすいように、4 つごとの頭は枠を少し明るくする。
            .border(
                if (isSounding || isSelected) 2.dp else 1.dp,
                when {
                    isSounding || isSelected -> Color.White
                    step != REST -> UserColor
                    index % 4 == 0 -> MarkLine
                    else -> QuietLine
                },
                ItemShape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                if (isSelected) selected = true
            },
        Alignment.Center,
    ) {
        if (text.isNotEmpty()) Text(text, color = Color.White, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun stepColor(step: Step) = when (step) {
    REST -> QuietLine
    "o", HOLD -> UserColor.copy(alpha = 0.3f)
    "x" -> UserColor.copy(alpha = 0.6f)
    else -> UserColor
}

@get:StringRes
private val Step.strengthLabel
    get() = when (this) {
        REST -> R.string.step_rest
        "o" -> R.string.step_soft
        HOLD -> R.string.step_hold
        "X" -> R.string.step_strong
        else -> R.string.step_normal
    }

@get:StringRes
private val Track.label
    get() = when (this) {
        Track.ARPEGGIO -> R.string.section_arpeggio
        Track.BASS -> R.string.section_bass
        Track.KICK -> R.string.track_kick
        Track.SNARE -> R.string.track_snare
        Track.CLAP -> R.string.track_clap
        Track.HAT -> R.string.track_hat
        Track.OPEN_HAT -> R.string.track_open_hat
        Track.COWBELL -> R.string.track_cowbell
        Track.SAMPLE_1 -> R.string.sample_1
        Track.SAMPLE_2 -> R.string.sample_2
    }

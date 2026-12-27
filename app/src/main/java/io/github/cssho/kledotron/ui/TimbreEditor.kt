package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.SampleMode
import io.github.cssho.kledotron.patch.TimbreItem
import io.github.cssho.kledotron.patch.TimbrePart
import io.github.cssho.kledotron.patch.TimbreScale
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.roundToInt

private val NOTE_NAMES = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

/** ボイスとエフェクトの音色を編集する。項目は [TimbreItem] の表から並べる。 */
@Composable
fun TimbreEditor(
    holder: PatchHolder,
    sources: SourceRegistry,
    studio: SampleStudio,
    samples: SampleStore,
    songStep: State<Int?>,
    isWide: Boolean,
    onEnable: (Source) -> Unit,
) {
    var part by rememberSaveable { mutableStateOf(TimbrePart.PAD) }
    var showsAll by rememberSaveable { mutableStateOf(false) }
    // 消したままのパートに気づかず、音が出ないと迷わせない。
    DisposableEffect(holder) { onDispose { holder.soloOnly(null) } }

    // サンプルの 2 つは、1 つの項目にまとめる。
    val parts = TimbrePart.entries - TimbrePart.SAMPLE_2
    EvenRows(parts, if (isWide) parts.size else parts.size / 2) { _, item ->
        ChoiceCell(
            stringResource(item.label),
            item == part || item.slot != null && part.slot != null,
            {
                if (item != part) holder.soloOnly(null)
                part = item
            },
            Modifier.weight(1f),
        )
    }
    val columns = if (isWide) 2 else 1
    val (basic, others) = remember(part) { TimbreItem.entries.filter { it.part == part }.partition { it.isBasic } }
    if (part.slot != null) {
        val select = { next: TimbrePart ->
            // 「これだけ聴く」は、2 つのサンプルをまとめて鳴らすので、切り替えても続ける。
            if (holder.solo == part) holder.soloOnly(next)
            part = next
        }
        SampleEditor(holder, studio, samples, songStep, part, select) { Items(holder, basic.filter { it.isUsedIn(holder) }, columns) }
        if (holder.samples[checkNotNull(part.slot)] == null) return
    } else {
        Items(holder, basic, columns)
    }
    if (part == TimbrePart.EFFECTS) VoiceNote(holder, sources, onEnable)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        ChoiceCell(
            stringResource(if (showsAll) R.string.timbre_less else R.string.timbre_more),
            showsAll,
            { showsAll = !showsAll },
            Modifier.weight(1f),
        )
        if (part.canSolo) {
            val isSolo = holder.solo == part
            ChoiceCell(
                stringResource(if (isSolo) R.string.timbre_solo_on else R.string.timbre_solo),
                isSolo,
                { holder.soloOnly(if (isSolo) null else part) },
                Modifier.weight(1f),
                isSounding = isSolo,
            )
        }
    }
    // 逆再生は、オンとオフだけのボタンが別にある。
    if (showsAll) Items(holder, others.filter { it.id != "reverse" }, columns)
}

/** 今の鳴らし方で効く項目か。 */
private fun TimbreItem.isUsedIn(holder: PatchHolder): Boolean {
    val mode = part.slot?.let { holder.samples[it] }?.mode ?: return true
    return when (id) {
        "root" -> mode == SampleMode.SING
        "decay" -> mode != SampleMode.FLOW
        else -> true
    }
}

/** ボコーダーを使う時の、マイクの許可と注意。 */
@Composable
private fun VoiceNote(holder: PatchHolder, sources: SourceRegistry, onEnable: (Source) -> Unit) {
    val isUsed by remember(holder) { derivedStateOf { holder.timbre[TimbreItem.VOCODER] > 0f } }
    if (!isUsed) return
    if (sources.singing.needsPermission) {
        TextButton({ onEnable(sources.microphones.first()) }) { Text(stringResource(R.string.vocoder_enable)) }
    } else {
        Text(stringResource(R.string.vocoder_note), color = QuietText, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Items(holder: PatchHolder, items: List<TimbreItem>, columns: Int) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        for (row in items.chunked(columns)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
                for (item in row) Item(holder, item, Modifier.weight(1f))
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Item(holder: PatchHolder, item: TimbreItem, modifier: Modifier) {
    // ほかの項目を動かしている間は、作り直さない。
    val value by remember(holder, item) { derivedStateOf { holder.timbre[item] } }
    val original by remember(holder, item) { derivedStateOf { holder.savedTimbre[item] } }
    val label = stringResource(item.label)
    if (item.scale.isStepped) {
        fun step(by: Int): (() -> Unit)? {
            val next = value.roundToInt() + by.toFloat()
            return { holder.editTimbre(item, next).also { holder.saveLastState() } }.takeIf { next in item.min..item.max }
        }
        val isChanged = value != original
        StepperFrame(
            if (isChanged) stringResource(R.string.timbre_original, label, item.format(original)) else label,
            item.format(value),
            onLess = step(-1),
            onMore = step(1),
            modifier,
        )
    } else {
        TimbreSlider(
            label,
            item.format(value),
            item.positionOf(value),
            item.positionOf(original),
            { holder.timbre[item].let(item::positionOf) },
            { holder.editTimbre(item, item.valueAt(it)) },
            { holder.editTimbre(item, holder.savedTimbre[item]) },
            holder::saveLastState,
            modifier,
        )
    }
}

/**
 * 横になぞって動かし、2 回タップすると元の値([original] の印)に戻る。
 *
 * 触れただけでは動かないので、縦のスクロールの途中で値が変わることはない。
 */
@Composable
private fun TimbreSlider(
    label: String,
    text: String,
    position: Float,
    original: Float,
    currentPosition: () -> Float,
    onChange: (Float) -> Unit,
    onReset: () -> Unit,
    onChangeFinished: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier
            .pointerInput(label) {
                var dragged = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragged = currentPosition() },
                    onDragEnd = onChangeFinished,
                    onDragCancel = onChangeFinished,
                ) { pointer, amount ->
                    pointer.consume()
                    dragged = (dragged + amount / size.width).coerceIn(0f, 1f)
                    onChange(dragged)
                }
            }
            .pointerInput(label) {
                detectTapGestures(
                    onDoubleTap = {
                        onReset()
                        onChangeFinished()
                    },
                )
            }
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = text
                progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
                setProgress {
                    onChange(it)
                    onChangeFinished()
                    true
                }
            },
    ) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), QuietText, maxLines = 1, style = MaterialTheme.typography.labelMedium)
            Text(text, color = Color.White, maxLines = 1, style = MaterialTheme.typography.labelMedium)
        }
        Canvas(Modifier.fillMaxWidth().height(32.dp)) {
            val inset = 8.dp.toPx()
            val y = size.height / 2
            fun at(position: Float) = Offset(inset + (size.width - inset * 2) * position, y)
            val stroke = 4.dp.toPx()
            drawLine(QuietLine, at(0f), at(1f), stroke, StrokeCap.Round)
            val mark = Offset(0f, 8.dp.toPx())
            drawLine(Color.Gray, at(original) - mark, at(original) + mark, 2.dp.toPx())
            if (position > 0f) drawLine(UserColor, at(0f), at(position), stroke, StrokeCap.Round)
            drawCircle(UserColor, inset, at(position))
        }
    }
}

@Composable
private fun TimbreItem.format(value: Float): String = when (scale) {
    TimbreScale.SHARE -> stringResource(R.string.unit_percent, (value * 100).roundToInt())
    TimbreScale.RESONANCE -> stringResource(R.string.unit_percent, (positionOf(value) * 100).roundToInt())
    TimbreScale.SECONDS ->
        if (value < 0.1f) {
            stringResource(R.string.unit_milliseconds, (value * 1000).short())
        } else {
            stringResource(R.string.unit_seconds, value.short())
        }
    TimbreScale.HERTZ, TimbreScale.HERTZ_WIDTH ->
        if (value < 1000f) {
            stringResource(R.string.unit_hertz, value.short())
        } else {
            stringResource(R.string.unit_kilohertz, (value / 1000).short())
        }
    TimbreScale.CENTS -> stringResource(R.string.unit_cents, (value * 100).roundToInt())
    TimbreScale.NOTE -> value.roundToInt().let { NOTE_NAMES[it % 12] + (it / 12 - 1) }
    TimbreScale.STEPS -> value.roundToInt().toString()
    TimbreScale.SEMITONES -> value.roundToInt().let { if (it > 0) "+$it" else it.toString() }
}

/** 有効数字 2 桁。 */
private fun Float.short(): String =
    BigDecimal(toDouble()).round(MathContext(2)).stripTrailingZeros().toPlainString()

private val TimbrePart.label
    @StringRes get() = when (this) {
        TimbrePart.PAD -> R.string.section_pad
        TimbrePart.ARPEGGIO -> R.string.section_arpeggio
        TimbrePart.DRUMS -> R.string.section_drums
        TimbrePart.BASS -> R.string.section_bass
        TimbrePart.SAMPLE_1, TimbrePart.SAMPLE_2 -> R.string.section_samples
        TimbrePart.EFFECTS -> R.string.timbre_effects
    }

private val TimbreItem.label
    @StringRes get() = when (this) {
        TimbreItem.SAMPLE_1_LEVEL, TimbreItem.SAMPLE_2_LEVEL -> R.string.timbre_level
        TimbreItem.SAMPLE_1_CUTOFF, TimbreItem.SAMPLE_2_CUTOFF -> R.string.timbre_cutoff
        TimbreItem.SAMPLE_1_REVERB, TimbreItem.SAMPLE_2_REVERB -> R.string.timbre_reverb
        TimbreItem.SAMPLE_1_DELAY, TimbreItem.SAMPLE_2_DELAY -> R.string.timbre_delay
        TimbreItem.SAMPLE_1_DECAY, TimbreItem.SAMPLE_2_DECAY -> R.string.timbre_decay
        TimbreItem.SAMPLE_1_PITCH, TimbreItem.SAMPLE_2_PITCH -> R.string.sample_pitch
        TimbreItem.SAMPLE_1_ROOT, TimbreItem.SAMPLE_2_ROOT -> R.string.sample_root
        TimbreItem.SAMPLE_1_START, TimbreItem.SAMPLE_2_START -> R.string.sample_start
        TimbreItem.SAMPLE_1_END, TimbreItem.SAMPLE_2_END -> R.string.sample_end
        TimbreItem.SAMPLE_1_REVERSE, TimbreItem.SAMPLE_2_REVERSE -> R.string.sample_reverse
        TimbreItem.PAD_LEVEL, TimbreItem.ARP_LEVEL, TimbreItem.BASS_LEVEL -> R.string.timbre_level
        TimbreItem.PAD_CUTOFF, TimbreItem.ARP_CUTOFF, TimbreItem.DRUM_CUTOFF, TimbreItem.BASS_CUTOFF -> R.string.timbre_cutoff
        TimbreItem.PAD_ATTACK, TimbreItem.ARP_ATTACK, TimbreItem.BASS_ATTACK -> R.string.timbre_attack
        TimbreItem.PAD_RELEASE, TimbreItem.BASS_RELEASE -> R.string.timbre_release
        TimbreItem.PAD_SOFT, TimbreItem.ARP_SOFT, TimbreItem.BASS_SOFT -> R.string.timbre_soft
        TimbreItem.PAD_REVERB, TimbreItem.ARP_REVERB, TimbreItem.DRUM_REVERB, TimbreItem.BASS_REVERB -> R.string.timbre_reverb
        TimbreItem.PAD_DAMPING, TimbreItem.ARP_DAMPING, TimbreItem.BASS_DAMPING -> R.string.timbre_resonance
        TimbreItem.PAD_REGISTER, TimbreItem.ARP_REGISTER, TimbreItem.BASS_REGISTER -> R.string.timbre_register
        TimbreItem.PAD_DETUNE, TimbreItem.BASS_DETUNE -> R.string.timbre_detune
        TimbreItem.PAD_DELAY, TimbreItem.ARP_DELAY, TimbreItem.DRUM_DELAY, TimbreItem.BASS_DELAY -> R.string.timbre_delay
        TimbreItem.ARP_DECAY, TimbreItem.BASS_DECAY -> R.string.timbre_decay
        TimbreItem.ARP_SWEEP, TimbreItem.BASS_SWEEP -> R.string.timbre_sweep
        TimbreItem.ARP_PLUCK -> R.string.timbre_pluck
        TimbreItem.ARP_SUB -> R.string.timbre_sub
        TimbreItem.ARP_WIDTH -> R.string.timbre_width
        TimbreItem.DRUM_LEVEL -> R.string.timbre_drum_level
        TimbreItem.DRUM_KICK -> R.string.timbre_kick
        TimbreItem.DRUM_SNARE -> R.string.timbre_snare
        TimbreItem.DRUM_HAT -> R.string.timbre_hat
        TimbreItem.DRUM_CLAP -> R.string.track_clap
        TimbreItem.DRUM_OPEN_HAT -> R.string.track_open_hat
        TimbreItem.DRUM_COWBELL -> R.string.track_cowbell
        TimbreItem.DRUM_CLAP_DECAY -> R.string.timbre_clap_decay
        TimbreItem.DRUM_OPEN_HAT_DECAY -> R.string.timbre_open_hat_decay
        TimbreItem.DRUM_COWBELL_DECAY -> R.string.timbre_cowbell_decay
        TimbreItem.DRUM_KICK_TONE -> R.string.timbre_kick_tone
        TimbreItem.DRUM_KICK_SWEEP -> R.string.timbre_kick_sweep
        TimbreItem.DRUM_COWBELL_TONE -> R.string.timbre_cowbell_tone
        TimbreItem.DRUM_SNARE_RING -> R.string.timbre_snare_ring
        TimbreItem.DRUM_HAT_METAL -> R.string.timbre_hat_metal
        TimbreItem.DRUM_RAIN -> R.string.timbre_rain
        TimbreItem.DRUM_KICK_DECAY -> R.string.timbre_kick_decay
        TimbreItem.DRUM_SNARE_DECAY -> R.string.timbre_snare_decay
        TimbreItem.DRUM_HAT_DECAY -> R.string.timbre_hat_decay
        TimbreItem.BASS_SUB -> R.string.timbre_bass_sub
        TimbreItem.BASS_DRIVE -> R.string.timbre_drive
        TimbreItem.BASS_WOBBLE -> R.string.timbre_wobble
        TimbreItem.BASS_VOWEL -> R.string.timbre_vowel
        TimbreItem.BASS_GROWL -> R.string.timbre_growl
        TimbreItem.BASS_WOBBLE_STEPS -> R.string.timbre_wobble_steps
        TimbreItem.BASS_SUSTAIN -> R.string.timbre_sustain
        TimbreItem.BASS_GLIDE -> R.string.timbre_glide
        TimbreItem.DELAY_STEPS -> R.string.timbre_delay_steps
        TimbreItem.DELAY_FEEDBACK -> R.string.timbre_delay_feedback
        TimbreItem.DELAY_CUTOFF -> R.string.timbre_delay_cutoff
        TimbreItem.REVERB_LEVEL -> R.string.timbre_reverb_level
        TimbreItem.REVERB_SECONDS -> R.string.timbre_reverb_seconds
        TimbreItem.VOCODER -> R.string.timbre_vocoder
        TimbreItem.REVERB_CUTOFF -> R.string.timbre_reverb_cutoff
    }

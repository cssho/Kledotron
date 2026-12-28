package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.source.SourceRegistry
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val NOTE_NAMES = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

/**
 * 音を出すパートの項目の分け方。並びは、書いた順。
 *
 * @param title 見出し。よく使う先頭の枠には付けない。
 * @param ids [TimbreItem.id]。パートにないものは出さない。サンプルの使う範囲は、波形の下で決める。
 */
enum class TimbreGroup(@param:StringRes val title: Int?, private vararg val ids: String) {
    MAIN(null, "level", "cutoff"),
    WOBBLE(R.string.destination_wobble, "wobble", "wobble_steps"),
    SHAPE(R.string.timbre_shape, "attack", "decay", "sustain", "release"),
    TONE(
        R.string.timbre_tone,
        "soft", "damping", "sweep", "pluck", "drive", "vowel", "growl", "pitch", "root", "register", "detune", "sub", "glide",
    ),
    SPACE(R.string.timbre_space, "delay", "reverb", "width"),
    ;

    fun itemsOf(part: TimbrePart): List<TimbreItem> {
        val items = TimbreItem.entries.filter { it.part == part }.associateBy { it.id }
        return ids.mapNotNull(items::get)
    }
}

/** ボイスとエフェクトの音色を編集する。項目は [TimbreItem] の表から並べる。 */
@Composable
fun TimbreEditor(part: TimbrePart, onPart: (TimbrePart) -> Unit, holder: PatchHolder, tools: EditorTools, columns: Int) {
    when {
        part.slot != null -> {
            val select = { next: TimbrePart ->
                // 「ソロ」は、2 つのサンプルをまとめて鳴らすので、切り替えても続ける。
                if (holder.solo == part) holder.soloOnly(next)
                onPart(next)
            }
            SampleEditor(holder, tools.studio, tools.samples, tools.songStep, part, select) { VoiceItems(part, holder, columns) }
        }
        part == TimbrePart.DRUMS -> DrumItems(holder, columns)
        part == TimbrePart.EFFECTS -> EffectItems(holder, tools.sources, columns)
        else -> VoiceItems(part, holder, columns)
    }
}

@Composable
private fun VoiceItems(part: TimbrePart, holder: PatchHolder, columns: Int) {
    for (group in TimbreGroup.entries) {
        val items = remember(part, group) { group.itemsOf(part) }.filter { it.isUsedIn(holder) }
        when {
            items.isEmpty() -> Unit
            group.title == null -> Items(holder, items, columns)
            else -> Group(stringResource(group.title)) { Items(holder, items, columns) }
        }
    }
}

/** ドラムのうち、1 つの楽器だけに効く項目。先頭は音量。 */
private enum class Drum(vararg val items: TimbreItem) {
    KICK(TimbreItem.DRUM_KICK, TimbreItem.DRUM_KICK_DECAY, TimbreItem.DRUM_KICK_TONE, TimbreItem.DRUM_KICK_SWEEP),
    SNARE(TimbreItem.DRUM_SNARE, TimbreItem.DRUM_SNARE_DECAY, TimbreItem.DRUM_SNARE_RING),
    HAT(TimbreItem.DRUM_HAT, TimbreItem.DRUM_HAT_DECAY, TimbreItem.DRUM_HAT_METAL),
    OPEN_HAT(TimbreItem.DRUM_OPEN_HAT, TimbreItem.DRUM_OPEN_HAT_DECAY),
    CLAP(TimbreItem.DRUM_CLAP, TimbreItem.DRUM_CLAP_DECAY),
    COWBELL(TimbreItem.DRUM_COWBELL, TimbreItem.DRUM_COWBELL_DECAY, TimbreItem.DRUM_COWBELL_TONE),
}

/** どの楽器にも属さない、ドラム全体の項目。雨は拍を刻まないので、分けて出す。 */
private val DRUMS_IN_COMMON =
    TimbreItem.entries.filter { it.part == TimbrePart.DRUMS } - Drum.entries.flatMap { it.items.asList() }.toSet() -
        TimbreItem.DRUM_RAIN

/** 全体に効く項目、比べながら決める音量、楽器ごとの細かい項目の順に並べる。 */
@Composable
private fun DrumItems(holder: PatchHolder, columns: Int) {
    Group(stringResource(R.string.timbre_drums_common)) {
        Items(holder, DRUMS_IN_COMMON, columns) { it.shortLabel }
    }
    Group(stringResource(R.string.timbre_drum_levels)) {
        Items(holder, Drum.entries.map { it.items.first() }, columns)
    }
    for (drum in Drum.entries) {
        val details = drum.items.drop(1)
        if (details.isEmpty()) continue
        Group(stringResource(drum.items.first().label)) { Items(holder, details, columns) { it.shortLabel } }
    }
    if (holder.hasRain) {
        Group(stringResource(R.string.timbre_background)) { Items(holder, listOf(TimbreItem.DRUM_RAIN), columns) }
    }
}

/** 響きを足すもの、曲全体の音を変えるもの、声の順に、エフェクトごとに分けて並べる。 */
@Composable
private fun EffectItems(holder: PatchHolder, sources: SourceRegistry, columns: Int) {
    @Composable
    fun Effect(@StringRes title: Int, vararg items: TimbreItem) {
        Group(stringResource(title)) {
            Items(holder, items.asList(), columns) { it.shortLabel }
        }
    }
    Effect(R.string.timbre_reverb, TimbreItem.REVERB_LEVEL, TimbreItem.REVERB_SECONDS, TimbreItem.REVERB_CUTOFF)
    Effect(R.string.timbre_delay, TimbreItem.DELAY_STEPS, TimbreItem.DELAY_FEEDBACK, TimbreItem.DELAY_CUTOFF)
    Group(stringResource(R.string.timbre_texture)) {
        Items(holder, listOf(TimbreItem.DRIVE, TimbreItem.CRUSH, TimbreItem.CHORUS), columns)
    }
    Effect(R.string.timbre_phaser, TimbreItem.PHASER, TimbreItem.PHASER_STEPS)
    Effect(R.string.timbre_gate, TimbreItem.GATE, TimbreItem.GATE_STEPS)
    Group(stringResource(R.string.timbre_vocoder)) {
        Items(holder, listOf(TimbreItem.VOCODER), columns) { it.shortLabel }
        VoiceNote(holder, sources)
    }
}

/** 見出しの付いた、ひとまとまりの項目。 */
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(1.dp, QuietLine, RoundedCornerShape(10.dp)).padding(12.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Text(title, Modifier.semantics { heading() }, Color.White, style = MaterialTheme.typography.titleSmall)
        content()
    }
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
private fun VoiceNote(holder: PatchHolder, sources: SourceRegistry) {
    val isUsed by remember(holder) { derivedStateOf { holder.timbre[TimbreItem.VOCODER] > 0f } }
    if (!isUsed) return
    val enable = rememberPermissionFlow(PermissionRequest.VOCODER, sources::restartVoice)
    if (sources.singing.needsPermission) {
        TextAction(enable) { Text(stringResource(R.string.vocoder_enable)) }
    } else {
        Text(stringResource(R.string.vocoder_note), color = QuietText, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Items(holder: PatchHolder, items: List<TimbreItem>, columns: Int, title: (TimbreItem) -> Int = { it.label }) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        for (row in items.chunked(columns)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
                for (item in row) Item(holder, item, title(item), Modifier.weight(1f))
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Item(holder: PatchHolder, item: TimbreItem, @StringRes title: Int, modifier: Modifier) {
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
        val shown = stringResource(title)
        StepperFrame(
            if (isChanged) stringResource(R.string.timbre_original, shown, item.format(original)) else shown,
            item.format(value),
            onLess = step(-1),
            onMore = step(1),
            modifier,
            spoken = label,
        )
    } else {
        TimbreSlider(
            label,
            stringResource(title),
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
 *
 * @param label 読み上げる名前。
 * @param title 表示する名前。見出しの下では、楽器やエフェクトの名前を省く。
 */
@Composable
private fun TimbreSlider(
    label: String,
    title: String,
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
            Text(title, Modifier.weight(1f), QuietText, maxLines = 1, style = MaterialTheme.typography.labelMedium)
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

/** 楽器やエフェクトの見出しの下で使う、その名前を省いた名前。 */
private val TimbreItem.shortLabel
    @StringRes get() = when (this) {
        TimbreItem.DRUM_LEVEL,
        TimbreItem.DRUM_KICK,
        TimbreItem.DRUM_SNARE,
        TimbreItem.DRUM_HAT,
        TimbreItem.DRUM_OPEN_HAT,
        TimbreItem.DRUM_CLAP,
        TimbreItem.DRUM_COWBELL,
        TimbreItem.DRUM_RAIN,
        -> R.string.timbre_level
        TimbreItem.DRUM_KICK_DECAY,
        TimbreItem.DRUM_SNARE_DECAY,
        TimbreItem.DRUM_HAT_DECAY,
        TimbreItem.DRUM_OPEN_HAT_DECAY,
        TimbreItem.DRUM_CLAP_DECAY,
        TimbreItem.DRUM_COWBELL_DECAY,
        -> R.string.timbre_decay
        TimbreItem.DRUM_KICK_TONE, TimbreItem.DRUM_COWBELL_TONE -> R.string.timbre_pitch
        TimbreItem.DRUM_KICK_SWEEP -> R.string.timbre_attack_pitch
        TimbreItem.DRUM_SNARE_RING -> R.string.timbre_ring
        TimbreItem.DRUM_HAT_METAL -> R.string.timbre_metal
        TimbreItem.REVERB_LEVEL, TimbreItem.VOCODER -> R.string.timbre_amount
        TimbreItem.REVERB_SECONDS -> R.string.timbre_decay
        TimbreItem.REVERB_CUTOFF, TimbreItem.DELAY_CUTOFF -> R.string.timbre_cutoff
        TimbreItem.DELAY_STEPS -> R.string.timbre_interval
        TimbreItem.DELAY_FEEDBACK -> R.string.timbre_repeats
        TimbreItem.PHASER, TimbreItem.GATE -> R.string.timbre_depth
        TimbreItem.PHASER_STEPS, TimbreItem.GATE_STEPS -> R.string.timbre_cycle
        else -> label
    }

internal val TimbreItem.label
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
        TimbreItem.DRUM_OPEN_HAT -> R.string.timbre_open_hat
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
        TimbreItem.DRIVE -> R.string.timbre_drive
        TimbreItem.CRUSH -> R.string.timbre_crush
        TimbreItem.CHORUS -> R.string.timbre_chorus
        TimbreItem.PHASER -> R.string.timbre_phaser
        TimbreItem.PHASER_STEPS -> R.string.timbre_phaser_steps
        TimbreItem.GATE -> R.string.timbre_gate
        TimbreItem.GATE_STEPS -> R.string.timbre_gate_steps
        TimbreItem.REVERB_CUTOFF -> R.string.timbre_reverb_cutoff
    }

package io.github.cssho.kledotron.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.SAMPLE_SLOTS
import io.github.cssho.kledotron.patch.SampleMode
import io.github.cssho.kledotron.patch.TimbreItem
import io.github.cssho.kledotron.patch.TimbrePart
import io.github.cssho.kledotron.patch.Track
import io.github.cssho.kledotron.patch.localName
import io.github.cssho.kledotron.sample.MAX_SAMPLE_SECONDS
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.sample.SampleStudio.Stage
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 使う範囲を、これより短くはしない(全体に対する割合)。 */
private const val LEAST_RANGE = 0.01f

/** 録った音やファイルの音を、パッチに入れて整える所。 */
@Composable
fun SampleEditor(
    holder: PatchHolder,
    studio: SampleStudio,
    store: SampleStore,
    songStep: State<Int?>,
    part: TimbrePart,
    onSelect: (TimbrePart) -> Unit,
    sliders: @Composable () -> Unit,
) {
    val slot = part.slot ?: return
    val sample = holder.samples[slot]
    EvenRows(List(SAMPLE_SLOTS) { it }, SAMPLE_SLOTS) { _, index ->
        ChoiceCell(
            stringResource(if (index == 0) R.string.sample_1 else R.string.sample_2),
            index == slot,
            { onSelect(if (index == 0) TimbrePart.SAMPLE_1 else TimbrePart.SAMPLE_2) },
            Modifier.weight(1f),
            detail = holder.samples[index]?.label?.let { localName(it, stringResource(R.string.language)) }
                ?: stringResource(R.string.sample_empty),
        )
    }
    Sources(studio, slot, hasSample = sample != null)
    studio.failure?.let { Text(stringResource(it), color = Color.White, style = MaterialTheme.typography.bodyMedium) }
    if (sample == null) {
        Text(stringResource(R.string.sample_hint), color = QuietText, style = MaterialTheme.typography.bodySmall)
    } else {
        Waveform(holder, store, slot, sample.name)
        EvenRows(SampleMode.entries, SampleMode.entries.size) { _, mode ->
            ChoiceCell(stringResource(mode.label), mode == sample.mode, { holder.setSampleMode(slot, mode) }, Modifier.weight(1f))
        }
        Text(stringResource(sample.mode.hint), color = QuietText, style = MaterialTheme.typography.bodySmall)
        if (sample.mode != SampleMode.FLOW) TrackEditor(Track.ofSample(slot), holder, songStep)
        sliders()
        val reverse = TimbreItem.ofSample(slot, "reverse")
        val isReversed = holder.timbre[reverse] >= 0.5f
        ChoiceCell(
            stringResource(R.string.sample_reverse),
            isReversed,
            {
                holder.editTimbre(reverse, if (isReversed) 0f else 1f)
                holder.saveLastState()
            },
            Modifier.fillMaxWidth(),
        )
    }
    StudioDialog(studio)
}

/** 音を入れる方法と、外すボタン。 */
@Composable
private fun Sources(studio: SampleStudio, slot: Int, hasSample: Boolean) {
    val context = LocalContext.current
    val askToRecord = rememberPermissionFlow(PermissionRequest.RECORD_SAMPLE) { studio.record(slot) }
    // 選んでいる間に画面が作り直されても、選び始めた時の場所に入れる。
    var pickedSlot by rememberSaveable { mutableIntStateOf(slot) }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) studio.importFile(pickedSlot, uri) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        ChoiceCell(
            stringResource(R.string.sample_record),
            false,
            {
                val permission = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                if (permission == PackageManager.PERMISSION_GRANTED) studio.record(slot) else askToRecord()
            },
            Modifier.weight(1f),
        )
        ChoiceCell(
            stringResource(R.string.sample_pick),
            false,
            {
                pickedSlot = slot
                picker.launch(arrayOf("audio/*", "application/ogg"))
            },
            Modifier.weight(1f),
        )
        if (hasSample) ChoiceCell(stringResource(R.string.sample_remove), false, { studio.remove(slot) }, Modifier.weight(1f))
    }
}

private sealed interface Wave {
    data object Loading : Wave

    data object Missing : Wave

    class Loaded(val peaks: FloatArray, val seconds: Float) : Wave
}

/** 波形。両端の線をなぞって、使う範囲を決める。 */
@Composable
private fun Waveform(holder: PatchHolder, store: SampleStore, slot: Int, name: String) {
    val wave by produceState<Wave>(Wave.Loading, name) {
        value = Wave.Loading
        value = withContext(Dispatchers.IO) {
            store.read(name)?.let { Wave.Loaded(it.peaks(SampleStudio.WAVE_COLUMNS), it.seconds) } ?: Wave.Missing
        }
    }
    val first = TimbreItem.ofSample(slot, "start")
    val last = TimbreItem.ofSample(slot, "end")
    val (start, end) = holder.timbre[first] to holder.timbre[last]
    val loaded = wave as? Wave.Loaded
    if (wave == Wave.Missing) {
        Text(stringResource(R.string.sample_missing), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val length = seconds((loaded?.seconds ?: 0f) * (end - start).coerceAtLeast(0f))
    val description = stringResource(R.string.sample_wave, length)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .semantics { contentDescription = description }
                .pointerInput(slot, name) {
                    var item = first
                    var position = 0f
                    detectHorizontalDragGestures(
                        onDragStart = {
                            position = it.x / size.width
                            val timbre = holder.timbre
                            item = if (abs(position - timbre[first]) <= abs(position - timbre[last])) first else last
                            position = timbre[item]
                        },
                        onDragEnd = holder::saveLastState,
                        onDragCancel = holder::saveLastState,
                    ) { pointer, amount ->
                        pointer.consume()
                        position += amount / size.width
                        val timbre = holder.timbre
                        val value = if (item == first) {
                            position.coerceIn(0f, (timbre[last] - LEAST_RANGE).coerceAtLeast(0f))
                        } else {
                            position.coerceIn((timbre[first] + LEAST_RANGE).coerceAtMost(1f), 1f)
                        }
                        position = position.coerceIn(0f, 1f)
                        holder.editTimbre(item, item.valueAt(value))
                    }
                },
        ) {
            drawWave(loaded?.peaks, start, end)
            for (edge in listOf(start, end)) {
                val x = (edge * size.width).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                drawCircle(Color.White, 6.dp.toPx(), Offset(x, size.height / 2))
            }
        }
        Text(description, color = QuietText, style = MaterialTheme.typography.bodySmall)
    }
}

/** 波形を描く。[start]〜[end] の外は暗くする。 */
private fun DrawScope.drawWave(peaks: FloatArray?, start: Float, end: Float) {
    drawLine(QuietLine, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
    if (peaks == null) return
    val most = peaks.max().coerceAtLeast(0.01f)
    val pitch = size.width / peaks.size
    peaks.forEachIndexed { index, peak ->
        val position = (index + 0.5f) / peaks.size
        val height = (peak / most * size.height * 0.9f).coerceAtLeast(1f)
        drawRect(
            if (position in start..end) UserColor else QuietLine,
            Offset(index * pitch, (size.height - height) / 2),
            Size((pitch * 0.7f).coerceAtLeast(1f), height),
        )
    }
}

/** 録っている間、読んでいる間、使う所を選ぶ間の画面。 */
@Composable
private fun StudioDialog(studio: SampleStudio) {
    when (val stage = studio.stage) {
        Stage.Idle -> Unit
        Stage.Recording -> AlertDialog(
            onDismissRequest = {},
            modifier = DialogFrame,
            title = {
                val isReady = studio.recordedSeconds > 0f
                Text(stringResource(if (isReady) R.string.sample_recording else R.string.sample_preparing))
            },
            text = {
                // 録り始めに画面の大きさが変わらないように、数字と棒で高さをそろえる。
                Column(
                    Modifier.fillMaxWidth().height(72.dp),
                    Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    Alignment.CenterHorizontally,
                ) {
                    if (studio.recordedSeconds == 0f) {
                        Text(
                            studio.countdown.toString(),
                            Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                            UserColor,
                            fontSize = 56.sp,
                        )
                        return@Column
                    }
                    LinearProgressIndicator(
                        { studio.recordedSeconds / MAX_SAMPLE_SECONDS },
                        Modifier.fillMaxWidth(),
                        UserColor,
                        QuietLine,
                        drawStopIndicator = {},
                    )
                    Text(stringResource(R.string.sample_recorded_time, seconds(studio.recordedSeconds), MAX_SAMPLE_SECONDS))
                }
            },
            confirmButton = {
                TextButton(studio::finishRecording, enabled = studio.recordedSeconds > 0f) {
                    Text(stringResource(R.string.sample_finish))
                }
            },
            dismissButton = { TextButton(studio::cancel) { Text(stringResource(R.string.cancel)) } },
        )
        Stage.Working -> AlertDialog(
            onDismissRequest = {},
            modifier = DialogFrame,
            title = { Text(stringResource(R.string.sample_working)) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth(), UserColor, QuietLine) },
            confirmButton = {},
        )
        is Stage.Choosing -> Chooser(studio, stage)
    }
}

/** 長いファイルの、使う 8 秒を選ぶ。 */
@Composable
private fun Chooser(studio: SampleStudio, stage: Stage.Choosing) {
    val pcm = stage.pcm
    val width = (MAX_SAMPLE_SECONDS / pcm.seconds).coerceAtMost(1f)
    var start by remember(stage) { mutableFloatStateOf(0f) }
    val moveTo by rememberUpdatedState { center: Float -> start = (center - width / 2).coerceIn(0f, 1f - width) }
    val startFrame = { (start.toDouble() * pcm.samples.size).toInt() }
    AlertDialog(
        onDismissRequest = studio::cancel,
        modifier = DialogFrame,
        title = { Text(stringResource(R.string.sample_choose_title, MAX_SAMPLE_SECONDS)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val from = seconds(start * pcm.seconds)
                val description = stringResource(R.string.sample_choose_from, from, seconds(pcm.seconds))
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .semantics { contentDescription = description }
                        .pointerInput(stage) { detectTapGestures { moveTo(it.x / size.width) } }
                        .pointerInput(stage) {
                            detectHorizontalDragGestures { pointer, _ ->
                                pointer.consume()
                                moveTo(pointer.position.x / size.width)
                            }
                        },
                ) {
                    drawRect(UserColor.copy(alpha = 0.2f), Offset(start * size.width, 0f), Size(width * size.width, size.height))
                    drawWave(stage.peaks, start, start + width)
                }
                Text(description, style = MaterialTheme.typography.bodyMedium)
                TextButton({ studio.listenTo(startFrame()) }) { Text(stringResource(R.string.sample_listen)) }
            }
        },
        confirmButton = { TextButton({ studio.choose(startFrame()) }) { Text(stringResource(R.string.sample_use)) } },
        dismissButton = { TextButton(studio::cancel) { Text(stringResource(R.string.cancel)) } },
    )
}

@get:StringRes
private val SampleMode.label
    get() = when (this) {
        SampleMode.HIT -> R.string.sample_hit
        SampleMode.SING -> R.string.sample_sing
        SampleMode.FLOW -> R.string.sample_flow
    }

@get:StringRes
private val SampleMode.hint
    get() = when (this) {
        SampleMode.HIT -> R.string.sample_hit_hint
        SampleMode.SING -> R.string.sample_sing_hint
        SampleMode.FLOW -> R.string.sample_flow_hint
    }

private fun seconds(value: Float) = String.format(Locale.ROOT, "%.1f", value)

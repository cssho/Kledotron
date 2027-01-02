package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchEntry
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.patch.shownName
import io.github.cssho.kledotron.patch.songName
import io.github.cssho.kledotron.show.showColors
import io.github.cssho.kledotron.ui.DialogFrame
import io.github.cssho.kledotron.ui.TextAction
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.launch

private const val MAX_NAME_LENGTH = 30

private sealed interface PickerDialog {
    data object Choose : PickerDialog

    /** @param then 保存した後に切り替えるパッチ。 */
    data class SaveAs(val then: PatchEntry? = null) : PickerDialog

    data class Rename(val entry: PatchEntry) : PickerDialog

    data class Delete(val entry: PatchEntry) : PickerDialog

    data class Unsaved(val next: PatchEntry) : PickerDialog

    data object Failed : PickerDialog
}

/** 横に払ったとみなす幅。 */
private val SwipeLength = 48.dp

/**
 * 今のパッチの名前。押すと、選ぶ、保存する、名前を変える、削除するを行える。横に払うと、前後の曲へ替える。
 *
 * @param nameModifier 押せる曲名の部分に付ける。[modifier] は、払える範囲の全体。
 * @param wanted ほかの場所で選んだ曲の ID。保存していない変更があれば、ここで確かめてから替える。
 */
@Composable
fun PatchPicker(holder: PatchHolder, wanted: String?, onTaken: () -> Unit, modifier: Modifier = Modifier, nameModifier: Modifier = Modifier) {
    var dialog by remember { mutableStateOf<PickerDialog?>(null) }
    val close = { dialog = null }
    fun finish(succeeded: Boolean, next: PickerDialog? = null) {
        dialog = if (succeeded) next else PickerDialog.Failed
    }
    /** 必要なら切り替えまで続けて行う。 */
    fun finishSaving(succeeded: Boolean, then: PatchEntry?) =
        finish(succeeded && (then == null || holder.select(then.id)))

    fun choose(entry: PatchEntry) = when {
        holder.isModified -> dialog = PickerDialog.Unsaved(entry)
        entry.id == holder.currentId -> close()
        else -> finish(holder.select(entry.id))
    }
    LaunchedEffect(wanted) {
        if (wanted == null) return@LaunchedEffect
        holder.entries.find { it.id == wanted }?.let(::choose)
        onTaken()
    }
    /** 一覧の順に進む。端まで行ったら、反対の端へ回る。 */
    fun move(by: Int) {
        val entries = holder.entries
        val at = entries.indexOfFirst { it.id == holder.currentId }
        // 今の曲を一覧から消した後は、端から始める。
        choose(entries[if (at < 0 && by > 0) 0 else (at.coerceAtLeast(0) + by).mod(entries.size)])
    }
    val slide = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val swipes = Modifier.pointerInput(holder) {
        fun settle(moves: Boolean) {
            val direction = -slide.value.sign
            scope.launch {
                if (moves) {
                    move(direction.toInt())
                    // 次の曲名は、払った向きの反対側から入ってくる。
                    slide.snapTo(direction * SwipeLength.toPx())
                }
                slide.animateTo(0f, tween(MOVE_MILLIS))
            }
        }
        detectHorizontalDragGestures(
            onDragEnd = { settle(abs(slide.value) >= SwipeLength.toPx()) },
            onDragCancel = { settle(moves = false) },
        ) { change, amount ->
            change.consume()
            scope.launch { slide.snapTo(slide.value + amount) }
        }
    }
    val next = stringResource(R.string.patch_next)
    val previous = stringResource(R.string.patch_previous)
    Box(modifier.fillMaxWidth().clip(ItemShape).then(swipes)) {
        Row(
            nameModifier
                .graphicsLayer {
                    translationX = slide.value
                    alpha = 1f - (abs(slide.value) / (SwipeLength.toPx() * 3)).coerceAtMost(0.8f)
                }
                .clip(ItemShape)
                .clickable(role = Role.Button) { dialog = PickerDialog.Choose }
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(next) { move(1).let { true } },
                        CustomAccessibilityAction(previous) { move(-1).let { true } },
                    )
                }
                .heightIn(min = 48.dp)
                .padding(end = 8.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            PatchDot(holder.color, holder.theory.root)
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    holder.shownName,
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (holder.isModified) {
                    Text(
                        stringResource(R.string.patch_modified),
                        color = QuietText,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
            Symbol(Symbols.ChevronDown, label = null, tint = QuietText, size = 18.dp)
            Text(
                stringResource(R.string.bpm, holder.theory.tempo.roundToInt()),
                color = QuietText,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
    when (val current = dialog) {
        null -> Unit
        PickerDialog.Choose -> ChooseDialog(
            holder,
            onChoose = ::choose,
            onSaveAs = { dialog = PickerDialog.SaveAs() },
            onOverwrite = { finish(holder.overwrite()) },
            onRename = { dialog = PickerDialog.Rename(it) },
            onDelete = { dialog = PickerDialog.Delete(it) },
            onClose = close,
        )
        is PickerDialog.SaveAs -> NameDialog(
            title = R.string.patch_save_as,
            initial = holder.shownName,
            onDone = { finishSaving(holder.saveAs(it), current.then) },
            onCancel = close,
        )
        is PickerDialog.Rename -> NameDialog(
            title = R.string.patch_rename,
            initial = current.entry.name,
            onDone = { finish(holder.rename(current.entry.id, it), PickerDialog.Choose) },
            onCancel = close,
        )
        is PickerDialog.Delete -> AlertDialog(
            onDismissRequest = close,
            modifier = DialogFrame,
            text = { Text(stringResource(R.string.patch_delete_confirm, current.entry.name)) },
            confirmButton = {
                DialogButton(R.string.patch_delete) {
                    holder.delete(current.entry.id)
                    dialog = PickerDialog.Choose
                }
            },
            dismissButton = { DialogButton(R.string.cancel, close) },
        )
        is PickerDialog.Unsaved -> AlertDialog(
            onDismissRequest = close,
            modifier = DialogFrame,
            title = { Text(stringResource(R.string.patch_unsaved_title)) },
            text = { Text(stringResource(R.string.patch_unsaved, holder.shownName)) },
            confirmButton = {
                DialogButton(R.string.patch_save) {
                    if (holder.canOverwrite) {
                        finishSaving(holder.overwrite(), current.next)
                    } else {
                        dialog = PickerDialog.SaveAs(current.next)
                    }
                }
            },
            dismissButton = {
                DialogButton(R.string.cancel, close)
                DialogButton(R.string.patch_discard) { finish(holder.select(current.next.id)) }
            },
        )
        PickerDialog.Failed -> AlertDialog(
            onDismissRequest = close,
            modifier = DialogFrame,
            text = { Text(stringResource(R.string.patch_error)) },
            confirmButton = { DialogButton(R.string.close, close) },
        )
    }
}

@Composable
private fun ChooseDialog(
    holder: PatchHolder,
    onChoose: (PatchEntry) -> Unit,
    onSaveAs: () -> Unit,
    onOverwrite: () -> Unit,
    onRename: (PatchEntry) -> Unit,
    onDelete: (PatchEntry) -> Unit,
    onClose: () -> Unit,
) {
    val (presets, own) = holder.entries.partition { it.isPreset }
    AlertDialog(
        onDismissRequest = onClose,
        modifier = DialogFrame,
        title = { Text(stringResource(R.string.patch_choose)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), Arrangement.SpaceBetween) {
                    SectionTitle(R.string.patch_presets)
                    SectionTitle(R.string.key_tempo)
                }
                for (entry in presets) {
                    PatchName(entry, holder.currentId, Modifier.fillMaxWidth(), showsTempo = true) { onChoose(entry) }
                }
                if (own.isNotEmpty()) SectionTitle(R.string.patch_own)
                for (entry in own) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PatchName(entry, holder.currentId, Modifier.weight(1f)) { onChoose(entry) }
                        DialogButton(R.string.patch_rename) { onRename(entry) }
                        DialogButton(R.string.patch_delete) { onDelete(entry) }
                    }
                }
            }
        },
        confirmButton = {
            if (holder.canOverwrite && holder.isModified) DialogButton(R.string.patch_overwrite, onOverwrite)
            DialogButton(R.string.patch_save_as, onSaveAs)
        },
        dismissButton = { DialogButton(R.string.close, onClose) },
    )
}

@Composable
private fun SectionTitle(@StringRes text: Int) {
    Text(
        stringResource(text),
        Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp),
        color = QuietText,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun PatchName(entry: PatchEntry, currentId: String?, modifier: Modifier, showsTempo: Boolean = false, onClick: () -> Unit) {
    val isCurrent = entry.id == currentId
    Row(
        modifier
            .clip(ItemShape)
            .background(if (isCurrent) SelectedFill else Color.Transparent)
            .selectable(isCurrent, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PatchDot(entry.color, entry.root)
        Text(
            if (entry.isPreset) songName(entry.name) else entry.name,
            Modifier.weight(1f),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (showsTempo) {
            Text(
                entry.tempo.roundToInt().toString(),
                color = QuietText,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** ショー画面での、そのパッチの色。 */
@Composable
internal fun PatchDot(color: Int?, root: Int, modifier: Modifier = Modifier) {
    val tint = remember(color, root) { showColors(color, root).main }
    Box(modifier.size(8.dp).background(Color(tint.red, tint.green, tint.blue), CircleShape))
}

@Composable
private fun NameDialog(@StringRes title: Int, initial: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = DialogFrame,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME_LENGTH) },
                label = { Text(stringResource(R.string.patch_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextAction(onClick = { onDone(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.patch_save))
            }
        },
        dismissButton = { DialogButton(R.string.cancel, onCancel) },
    )
}

@Composable
private fun DialogButton(@StringRes text: Int, onClick: () -> Unit) {
    TextAction(onClick = onClick) { Text(stringResource(text)) }
}

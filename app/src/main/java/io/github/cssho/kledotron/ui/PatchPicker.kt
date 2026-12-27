package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchEntry
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.localName
import io.github.cssho.kledotron.patch.localPatchName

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

/** 今のパッチの名前。押すと、選ぶ、保存する、名前を変える、削除するを行える。 */
@Composable
fun PatchPicker(holder: PatchHolder, modifier: Modifier = Modifier) {
    var dialog by remember { mutableStateOf<PickerDialog?>(null) }
    val close = { dialog = null }
    fun finish(succeeded: Boolean, next: PickerDialog? = null) {
        dialog = if (succeeded) next else PickerDialog.Failed
    }
    /** 必要なら切り替えまで続けて行う。 */
    fun finishSaving(succeeded: Boolean, then: PatchEntry?) =
        finish(succeeded && (then == null || holder.select(then.id)))

    OutlinedButton(
        onClick = { dialog = PickerDialog.Choose },
        modifier,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(holder.localPatchName(stringResource(R.string.language)), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (holder.isModified) {
                Text(
                    stringResource(R.string.patch_modified),
                    color = UserColor,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
        }
    }

    when (val current = dialog) {
        null -> Unit
        PickerDialog.Choose -> ChooseDialog(
            holder,
            onChoose = { entry ->
                when {
                    holder.isModified -> dialog = PickerDialog.Unsaved(entry)
                    entry.id == holder.currentId -> close()
                    else -> finish(holder.select(entry.id))
                }
            },
            onSaveAs = { dialog = PickerDialog.SaveAs() },
            onOverwrite = { finish(holder.overwrite()) },
            onRename = { dialog = PickerDialog.Rename(it) },
            onDelete = { dialog = PickerDialog.Delete(it) },
            onClose = close,
        )
        is PickerDialog.SaveAs -> NameDialog(
            title = R.string.patch_save_as,
            initial = holder.localPatchName(stringResource(R.string.language)),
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
            text = { Text(stringResource(R.string.patch_unsaved, holder.localPatchName(stringResource(R.string.language)))) },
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
                SectionTitle(R.string.patch_presets)
                for (entry in presets) {
                    PatchName(entry, holder.currentId, Modifier.fillMaxWidth()) { onChoose(entry) }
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
        Modifier.padding(top = 8.dp),
        color = QuietText,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun PatchName(entry: PatchEntry, currentId: String?, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clickable(onClick = onClick).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (entry.isPreset) localName(entry.name, stringResource(R.string.language)) else entry.name,
            color = if (entry.id == currentId) UserColor else Color.White,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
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
            TextButton(onClick = { onDone(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.patch_save))
            }
        },
        dismissButton = { DialogButton(R.string.cancel, onCancel) },
    )
}

@Composable
private fun DialogButton(@StringRes text: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(text)) }
}

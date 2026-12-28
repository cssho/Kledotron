package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.label
import io.github.cssho.kledotron.show.Loop
import io.github.cssho.kledotron.show.Picture
import io.github.cssho.kledotron.show.rememberLoops
import io.github.cssho.kledotron.ui.FrameButton
import io.github.cssho.kledotron.ui.MainButton
import kotlin.math.min
import kotlin.math.roundToInt

/** 絵の見せ方。録画と設定の両方から選べる。 */
class PictureOptions(val picture: Picture, val hasCaption: Boolean, val onPicture: (Picture) -> Unit, val onCaption: (Boolean) -> Unit)

@Composable
fun PictureChoice(options: PictureOptions) =
    Segments(Picture.entries, options.picture, { stringResource(it.label) }, onSelect = options.onPicture)

/**
 * 動画の内容を決めて、録り始める。
 *
 * @param rounds 曲の何周分を録るか。
 */
@Composable
fun RecordEditor(
    options: PictureOptions,
    holder: PatchHolder,
    rounds: Int,
    onRounds: (Int) -> Unit,
    isRecordingSound: Boolean,
    onRecord: (Loop) -> Unit,
    onPictureOnly: () -> Unit,
) {
    val loops = rememberLoops(holder)
    val loop = loops.firstOrNull { it.rounds == rounds } ?: loops.first()
    PictureChoice(options)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(options.hasCaption, role = Role.Switch, onValueChange = options.onCaption),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.show_caption), Modifier.weight(1f), color = Color.White)
        Switch(options.hasCaption, onCheckedChange = null)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (item in loops) {
            val isChosen = item == loop
            FrameButton(
                { onRounds(item.rounds) },
                Modifier.semantics { selected = isChosen },
                container = if (isChosen) SelectedFill else Color.Transparent,
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Text(
                    stringResource(R.string.record_length, item.seconds.roundToInt(), item.rounds),
                    color = if (isChosen) Color.White else QuietText,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
    // 録音と録画は、同時にはできない。
    if (isRecordingSound) Text(stringResource(R.string.record_busy), color = QuietText, style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        FrameButton(onPictureOnly, Modifier.weight(1f)) { Text(stringResource(R.string.show_only), maxLines = 1) }
        MainButton({ onRecord(loop) }, Modifier.weight(1f), enabled = !isRecordingSound) {
            Symbol(Symbols.Record, label = null, Modifier.padding(end = 6.dp), size = 18.dp)
            Text(stringResource(R.string.record_start), maxLines = 1)
        }
    }
}

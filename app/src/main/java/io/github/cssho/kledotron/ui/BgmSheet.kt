package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.BGM_MINUTE_CHOICES
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Variation
import io.github.cssho.kledotron.patch.songName
import io.github.cssho.kledotron.play.BgmPlan
import io.github.cssho.kledotron.play.Join
import io.github.cssho.kledotron.show.Picture

/** BGM の決めごとを選んで、流し始める。 */
@Composable
fun BgmEditor(settings: Settings, holder: PatchHolder, isRecordingSound: Boolean, onStart: (BgmPlan) -> Unit) {
    val entries = holder.entries
    val presets = entries.filter { it.isPreset }.map { it.id }.toSet()
    val chosen = settings.bgmSongs ?: presets
    // 消した曲が残っていることがあるので、今ある曲だけを使う。
    val songs = entries.map { it.id }.filter { it in chosen }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Picker(
            stringResource(R.string.bgm_every),
            settings.bgmMinutes,
            BGM_MINUTE_CHOICES,
            { if (it == 0) stringResource(R.string.bgm_never) else stringResource(R.string.bgm_minutes, it) },
            settings::changeBgmEvery,
            Modifier.weight(1f),
        )
        Picker(
            stringResource(R.string.bgm_join),
            settings.bgmJoin,
            Join.entries,
            { stringResource(it.label) },
            settings::joinBgmBy,
            Modifier.weight(1f),
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Picker(
            stringResource(R.string.settings_picture),
            settings.bgmPicture,
            listOf(null) + Picture.entries,
            { stringResource(it?.label ?: R.string.bgm_picture_with_song) },
            settings::chooseBgmPicture,
            Modifier.weight(1f),
        )
        Picker(
            stringResource(R.string.key_variation),
            settings.bgmVariation,
            listOf(null) + Variation.entries,
            { stringResource(it?.label ?: R.string.bgm_per_song) },
            settings::varyBgm,
            Modifier.weight(1f),
        )
    }
    if (isRecordingSound) Text(stringResource(R.string.bgm_busy), color = QuietText, style = MaterialTheme.typography.bodySmall)
    MainButton(
        {
            val plan = BgmPlan(
                songs,
                settings.bgmMinutes,
                settings.bgmShuffles,
                settings.bgmVariation?.ordinal,
                settings.bgmJoin,
                settings.bgmPicture ?: settings.picture,
                changesPicture = settings.bgmPicture == null,
            )
            onStart(plan)
        },
        Modifier.fillMaxWidth(),
        enabled = songs.isNotEmpty() && !isRecordingSound,
    ) { Text(stringResource(R.string.bgm_start)) }
    SwitchRow(stringResource(R.string.show_caption), settings.bgmCaption, settings::captionBgm)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.bgm_songs), Modifier.weight(1f), QuietText, style = MaterialTheme.typography.labelMedium)
        if (songs.size < entries.size) {
            TextAction({ settings.chooseBgmSongs(entries.map { it.id }.toSet()) }) { Text(stringResource(R.string.bgm_all)) }
        }
    }
    Picker(
        stringResource(R.string.bgm_order),
        settings.bgmShuffles,
        listOf(true, false),
        { stringResource(if (it) R.string.bgm_shuffle else R.string.bgm_in_order) },
        settings::shuffleBgm,
        Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (entry in entries) {
            val isChosen = entry.id in chosen
            FrameButton(
                { settings.chooseBgmSongs(if (isChosen) chosen - entry.id else chosen + entry.id) },
                Modifier.semantics {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(isChosen)
                },
                container = if (isChosen) SelectedFill else Color.Transparent,
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Text(
                    if (entry.isPreset) songName(entry.name) else entry.name,
                    color = if (isChosen) Color.White else QuietText,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

private val Join.label
    get() = when (this) {
        Join.FADE -> R.string.bgm_join_fade
        Join.FILTER -> R.string.bgm_join_filter
        Join.ECHO -> R.string.bgm_join_echo
    }

package io.github.cssho.kledotron.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.PatchEntry
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.PatchLibrary
import io.github.cssho.kledotron.patch.songName
import io.github.cssho.kledotron.songs.News
import io.github.cssho.kledotron.songs.RELEASES

private const val STORE_PAGE = "https://play.google.com/store/apps/details?id=io.github.cssho.kledotron"

/** 新しい曲と、アプリの変更。曲を押すと、すぐに鳴らす。 */
@Composable
fun NewsEditor(news: News, holder: PatchHolder, onPlay: (String) -> Unit) {
    val links = LocalUriHandler.current
    val language = stringResource(R.string.language)
    if (news.needsNewerApp.isNotEmpty()) {
        EditorSection(stringResource(R.string.news_update_title)) {
            Text(stringResource(R.string.news_update, news.needsNewerApp.joinToString()), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            FrameButton({ links.openOrIgnore(STORE_PAGE) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.news_update_action)) }
        }
    }
    val arrived = news.songs.mapNotNull { song -> holder.songOf(song.id)?.let { song to it } }
    if (arrived.isNotEmpty()) {
        EditorSection(stringResource(R.string.news_songs)) {
            for ((song, entry) in arrived) {
                SongRow(entry, holder.noteOf(song.id, language), stringResource(if (song.isNew) R.string.news_new else R.string.news_revised)) { onPlay(entry.id) }
            }
        }
    }
    for (release in RELEASES) {
        EditorSection(stringResource(R.string.news_version, release.name)) {
            for (song in news.newSongsIn(release)) {
                val entry = holder.songOf(song) ?: continue
                SongRow(entry, holder.noteOf(song, language), stringResource(R.string.news_new)) { onPlay(entry.id) }
            }
            for (change in stringArrayResource(release.changes)) {
                Text(change, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun PatchHolder.songOf(song: String): PatchEntry? = entries.find { it.id == PatchLibrary.presetId(song) }

@Composable
private fun PatchHolder.noteOf(song: String, language: String): String =
    remember(song, language, entries) { infoOf(song)?.note?.inLanguage(language).orEmpty() }

@Composable
private fun SongRow(entry: PatchEntry, note: String, label: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ItemShape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        PatchDot(entry.color, entry.root)
        Column(Modifier.weight(1f)) {
            Text(songName(entry.name), color = Color.White, style = MaterialTheme.typography.bodyLarge)
            if (note.isNotEmpty()) Text(note, color = QuietText, style = MaterialTheme.typography.bodySmall)
        }
        if (label != null) Text(label, color = QuietText, style = MaterialTheme.typography.labelMedium)
    }
}

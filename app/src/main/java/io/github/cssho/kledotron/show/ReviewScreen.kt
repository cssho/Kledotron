package io.github.cssho.kledotron.show

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.ui.DialogFrame
import io.github.cssho.kledotron.ui.FrameButton
import io.github.cssho.kledotron.ui.MainButton
import io.github.cssho.kledotron.ui.Symbol
import io.github.cssho.kledotron.ui.Symbols
import io.github.cssho.kledotron.ui.TextAction

/** 録ったものをくり返し再生し、共有するか消すかを選ぶ。閉じても、ファイルは残る。 */
@Composable
fun ReviewScreen(saved: Recording.Saved, onClose: () -> Unit) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(true) }
    var asksDelete by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    Column(
        Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.weight(1f).clickable { isPlaying = !isPlaying },
            Alignment.Center,
        ) {
            Player(
                saved.file,
                isPlaying,
                Modifier.aspectRatio(ShowSize.width.toFloat() / ShowSize.height, matchHeightConstraintsFirst = true),
            )
            if (!saved.hasPicture) Text(stringResource(R.string.review_sound), color = Color.White)
        }
        Text(
            stringResource(if (saved.hasPicture) R.string.review_movie_place else R.string.review_sound_place),
            color = Color.White.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            FrameButton(onClose) { Symbol(Symbols.Close, R.string.show_close) }
            FrameButton({ isPlaying = !isPlaying }) {
                if (isPlaying) Symbol(Symbols.Pause, R.string.review_pause) else Symbol(Symbols.Play, R.string.review_play)
            }
            FrameButton({ asksDelete = true }) { Symbol(Symbols.Trash, R.string.review_delete) }
            MainButton({
                isPlaying = false
                share(context, saved)
            }) { Symbol(Symbols.Share, R.string.review_share) }
        }
    }
    if (asksDelete) {
        AlertDialog(
            onDismissRequest = { asksDelete = false },
            modifier = DialogFrame,
            text = { Text(stringResource(R.string.review_delete_question)) },
            confirmButton = {
                TextAction({
                    context.contentResolver.delete(saved.file, null, null)
                    onClose()
                }) { Text(stringResource(R.string.review_delete)) }
            },
            dismissButton = { TextAction({ asksDelete = false }) { Text(stringResource(R.string.review_keep)) } },
        )
    }
}

@Composable
private fun Player(file: Uri, isPlaying: Boolean, modifier: Modifier) = AndroidView(
    factory = { context ->
        VideoView(context).apply {
            setAudioFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            setOnPreparedListener { it.isLooping = true }
            setVideoURI(file)
        }
    },
    modifier,
    onRelease = VideoView::stopPlayback,
    update = { if (isPlaying) it.start() else it.pause() },
)

/** Android の共有画面に渡す。送る先は使う人が選び、アプリは通信しない。 */
private fun share(context: Context, saved: Recording.Saved) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = if (saved.hasPicture) "video/mp4" else "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, saved.file)
        clipData = ClipData.newUri(context.contentResolver, null, saved.file)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}

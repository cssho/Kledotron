package io.github.cssho.kledotron.show

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.source.SourceRegistry

/** 見せるための全画面の絵。なぞると、XY パッドと同じように音が変わる。 */
@Composable
fun ShowScreen(sources: SourceRegistry, onClose: () -> Unit) {
    val context = LocalContext.current
    val renderer = remember { ShowRenderer(context.applicationContext, sources) }
    var isRecording by remember { mutableStateOf(false) }
    DisposableEffect(renderer) { onDispose(renderer::release) }
    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        AndroidView(
            factory = { viewContext ->
                SurfaceView(viewContext).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = renderer.attach(holder.surface)

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) = renderer.detach()
                    })
                }
            },
            Modifier
                .aspectRatio(ShowSize.width.toFloat() / ShowSize.height)
                .pointerInput(sources) {
                    fun moveTo(position: Offset) {
                        sources.touchX.moveTo(position.x / size.width)
                        sources.touchY.moveTo(1f - position.y / size.height)
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        moveTo(down.position)
                        renderer.isTouched = true
                        drag(down.id) {
                            moveTo(it.position)
                            it.consume()
                        }
                        renderer.isTouched = false
                    }
                },
        )
        Row(
            Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onClose) { Text(stringResource(R.string.show_close)) }
            OutlinedButton(
                onClick = {
                    if (isRecording) {
                        renderer.stopRecording()
                    } else {
                        isRecording = true
                        renderer.record(seconds = 60f) { isRecording = false }
                    }
                },
            ) { Text(stringResource(if (isRecording) R.string.show_record_stop else R.string.show_record)) }
        }
    }
}

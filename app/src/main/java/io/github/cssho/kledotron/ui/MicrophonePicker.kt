package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.cssho.kledotron.KledotronApp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.audio.MicrophoneOption

/** 使うマイク。設定とサンプラーの、どちらで選んでも同じものが変わる。 */
@Composable
fun MicrophonePicker() {
    val microphones = (LocalContext.current.applicationContext as KledotronApp).microphones
    Picker(
        stringResource(R.string.microphone),
        microphones.chosen,
        microphones.options,
        { nameOf(it) },
        microphones::choose,
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun nameOf(option: MicrophoneOption): String {
    val name = when (option.kind) {
        MicrophoneOption.Kind.AUTO -> stringResource(R.string.microphone_auto)
        MicrophoneOption.Kind.BUILT_IN -> stringResource(R.string.microphone_built_in)
        MicrophoneOption.Kind.WIRED -> stringResource(R.string.microphone_wired)
        MicrophoneOption.Kind.USB -> option.name.ifEmpty { "USB" }
    }
    return if (option.isConnected) name else stringResource(R.string.microphone_missing, name)
}

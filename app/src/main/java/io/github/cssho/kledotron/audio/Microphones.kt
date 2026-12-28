package io.github.cssho.kledotron.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.Settings

/** 選べるマイク。[key] は、つなぎ直しても変わらない、覚えておくための名前。 */
data class MicrophoneOption(val key: String, val kind: Kind, val name: String = "", val isConnected: Boolean = true) {
    enum class Kind { AUTO, BUILT_IN, WIRED, USB }

    companion object {
        val AUTO = MicrophoneOption("", Kind.AUTO)

        fun of(kind: Kind, name: String = "") =
            MicrophoneOption(if (kind == Kind.USB) "usb:$name" else kind.name.lowercase(), kind, if (kind == Kind.USB) name else "")

        /** 覚えておいた名前から作る。つないでいるかは、まだ分からない。 */
        fun remembered(key: String): MicrophoneOption = when {
            key.startsWith("usb:") -> of(Kind.USB, key.removePrefix("usb:"))
            key == "wired" -> of(Kind.WIRED)
            key == "built_in" -> of(Kind.BUILT_IN)
            else -> AUTO
        }.let { if (it == AUTO) it else it.copy(isConnected = false) }
    }
}

/** 選択肢。選んでいるものが外れていても、選び直せるように残す。 */
fun microphoneOptions(connected: List<MicrophoneOption>, chosenKey: String): List<MicrophoneOption> {
    val options = (listOf(MicrophoneOption.AUTO) + connected.sortedBy { it.kind }).distinctBy { it.key }
    return if (options.any { it.key == chosenKey }) options else (options + MicrophoneOption.remembered(chosenKey)).distinctBy { it.key }
}

/**
 * 使うマイクを選ぶ。サンプルの録音、ボコーダー、「まわりの音」のすべてに効く。
 *
 * 選んだマイクが外れている間は、Android に任せる。Bluetooth のマイクは、使うと再生の音質が落ちるので出さない。
 */
class Microphones(context: Context, private val settings: Settings) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var devices = emptyList<Pair<MicrophoneOption, AudioDeviceInfo>>()

    var options by mutableStateOf(listOf(MicrophoneOption.AUTO))
        private set
    val chosen get() = options.first { it.key == settings.microphone || it == options.last() }

    /** 使うように頼む機器。null なら、Android に任せる。 */
    val device: AudioDeviceInfo? get() = devices.firstOrNull { it.first.key == settings.microphone }?.second

    init {
        val changes = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refresh()

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refresh()
        }
        // 登録すると、今つないでいるものも 1 度届く。
        manager.registerAudioDeviceCallback(changes, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun choose(option: MicrophoneOption) {
        settings.useMicrophone(option.key)
        refresh()
    }

    private fun refresh() {
        devices = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).mapNotNull { device -> optionOf(device)?.let { it to device } }
        options = microphoneOptions(devices.map { it.first }, settings.microphone)
        NativeEngine.useMicrophone(device?.id ?: 0)
    }

    private fun optionOf(device: AudioDeviceInfo) = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicrophoneOption.of(MicrophoneOption.Kind.BUILT_IN)
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> MicrophoneOption.of(MicrophoneOption.Kind.WIRED)
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY ->
            MicrophoneOption.of(MicrophoneOption.Kind.USB, device.productName.toString().trim())
        else -> null
    }
}

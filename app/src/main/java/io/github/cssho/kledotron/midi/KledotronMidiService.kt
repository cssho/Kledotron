package io.github.cssho.kledotron.midi

import android.media.midi.MidiDeviceService
import android.media.midi.MidiDeviceStatus
import android.media.midi.MidiReceiver
import io.github.cssho.kledotron.KledotronApp

/** 同じ端末のほかのアプリから、MIDI 機器として見えるようにする。使われている間だけ動く。 */
class KledotronMidiService : MidiDeviceService() {
    private val output get() = (application as KledotronApp).midi
    private var isOpen = false

    override fun onGetInputPortReceivers(): Array<MidiReceiver> = emptyArray()

    override fun onDeviceStatusChanged(status: MidiDeviceStatus) = update(status.getOutputPortOpenCount(0) > 0)

    override fun onClose() = update(false)

    private fun update(opens: Boolean) {
        val receiver = outputPortReceivers.firstOrNull()
        // どのスレッドで呼ばれるかは決まっていない。
        mainExecutor.execute {
            if (opens == isOpen) return@execute
            isOpen = opens
            output.onAppChanged(receiver.takeIf { opens })
        }
    }
}

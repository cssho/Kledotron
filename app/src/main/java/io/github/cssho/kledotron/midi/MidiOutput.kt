package io.github.cssho.kledotron.midi

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.audio.EngineStatus
import io.github.cssho.kledotron.audio.NativeEngine
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet

/** 音は耳に届くより前に作られるので、この間隔で取りに行けば間に合う。 */
private const val POLL_MILLIS = 5L
private const val BATCH = 64
/** Rust 側の「全部止める」の合図。 */
private const val RELEASE_ALL = 0xFF
/** 止める音が鳴る時刻から、つながりを切るまでの余裕。先に切ると、止める音が捨てられて鳴り続ける。 */
private const val CLOSE_DELAY_MILLIS = 300L

/** MIDI を受け取れる機器の受け口。[isFailed] は、選んだがつなげなかったことを表す。 */
data class MidiDestination(val name: String, val isOn: Boolean, val isFailed: Boolean)

/**
 * 鳴っている音を、USB の機器と、同じ端末のほかのアプリへ送る。
 *
 * [NativeEngine] から音を取り出して送る処理だけを専用のスレッドで行い、ほかは画面のスレッドで使う。
 */
class MidiOutput(context: Context, private val settings: Settings) {
    private val manager = context.getSystemService(MidiManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val sender = Handler(HandlerThread("midi").apply { start() }.looper)

    private val opened = mutableMapOf<Input, Connection>()
    private val failed = mutableSetOf<Input>()
    /** 止める音が届くのを待っているもの。閉じ終わるまで、開き直せない。 */
    private val closing = mutableSetOf<Input>()
    private var isActive = false

    var destinations by mutableStateOf(emptyList<MidiDestination>())
        private set

    /** ほかのアプリが、この音を受け取っているか。 */
    var isUsedByApp by mutableStateOf(false)
        private set

    private var appReceiver: MidiReceiver? = null

    /** 音を送る相手。送るスレッドからも読む。 */
    private val receivers = CopyOnWriteArraySet<MidiReceiver>()

    // 以下は、送るスレッドだけが触る。
    private val held = HeldNotes()
    private val batch = LongArray(BATCH * 2)
    private var lastNanos = 0L
    private var isSending = false

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) = sync()

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            failed.removeAll { it.deviceId == device.id }
            for (input in opened.keys.filter { it.deviceId == device.id }) opened.remove(input)?.let { close(input, it) }
            sync()
        }
    }

    /** 画面が見えている間と、演奏している間だけ、機器とつながる。 */
    @Suppress("DEPRECATION") // 代わりの関数は Android 13 から。
    fun start() {
        if (isActive) return
        isActive = true
        manager?.registerDeviceCallback(deviceCallback, main)
        sync()
    }

    fun stop() {
        isActive = false
        manager?.unregisterDeviceCallback(deviceCallback)
        for ((input, connection) in opened) close(input, connection)
        opened.clear()
    }

    fun setOn(name: String, isOn: Boolean) {
        settings.setMidiOn(name, isOn)
        failed.clear()
        sync()
    }

    /** ほかのアプリがつながった時と、離れた時に呼ばれる。 */
    fun onAppChanged(receiver: MidiReceiver?) {
        appReceiver?.let { remove(it) }
        appReceiver = receiver
        isUsedByApp = receiver != null
        receiver?.let(::add)
    }

    /** 今ある機器と、選ばれている機器に合わせて、つなぐか切る。 */
    private fun sync() {
        if (!isActive) return
        @Suppress("DEPRECATION")
        val inputs = manager?.devices.orEmpty().flatMap { info -> info.inputs().map { info to it } }
        for ((info, input) in inputs) {
            val isWanted = input.name in settings.midiDestinations
            if (isWanted && input !in opened && input !in closing && input !in failed) open(info, input)
            if (!isWanted) opened.remove(input)?.let { close(input, it) }
        }
        destinations = inputs.map { (_, input) ->
            MidiDestination(input.name, input.name in settings.midiDestinations, input in failed)
        }
    }

    private fun open(info: MidiDeviceInfo, input: Input) {
        val connection = Connection()
        opened[input] = connection
        manager?.openDevice(info, { device ->
            // 開くのを待つ間に、選ぶのをやめたり、画面を離れたりしたかもしれない。
            if (opened[input] !== connection) {
                device?.closeQuietly()
                return@openDevice
            }
            val port = device?.openInputPort(input.port)
            if (port == null) {
                Log.w("Kledotron", "MIDI device could not be opened")
                device?.closeQuietly()
                opened -= input
                failed += input
                sync()
                return@openDevice
            }
            connection.device = device
            connection.port = port
            add(port)
        }, main)
    }

    private fun close(input: Input, connection: Connection) {
        // まだ開いていなければ、開いた時に [open] が閉じる。
        val port = connection.port ?: return
        closing += input
        remove(port) { waitMillis ->
            main.postDelayed({
                port.closeQuietly()
                connection.device?.closeQuietly()
                closing -= input
                sync()
            }, waitMillis + CLOSE_DELAY_MILLIS)
        }
    }

    private fun add(receiver: MidiReceiver) {
        sender.post {
            receivers += receiver
            if (isSending) return@post
            isSending = true
            // 前に送り残した音は、もう古い。
            while (NativeEngine.takeNotes(batch) > 0) { // 読み捨てる。
            }
            NativeEngine.setSendsNotes(true)
            sender.post(::sendNext)
        }
    }

    /** [onRemoved] には、止める音が鳴るまでの時間を渡す。 */
    private fun remove(receiver: MidiReceiver, onRemoved: (waitMillis: Long) -> Unit = {}) {
        sender.post {
            receivers -= receiver
            // 残っている相手には、続きを送る。この相手だけ、鳴っている音を止める。
            val nanos = releaseNanos()
            for (message in held.releases()) receiver.sendMessage(message, nanos)
            onRemoved((nanos - System.nanoTime()).coerceAtLeast(0) / 1_000_000)
        }
    }

    private fun sendNext() {
        if (receivers.isEmpty()) {
            NativeEngine.setSendsNotes(false)
            held.clear()
            isSending = false
            return
        }
        do {
            val count = NativeEngine.takeNotes(batch)
            for (i in 0 until count) {
                lastNanos = batch[i * 2]
                val message = batch[i * 2 + 1].toInt()
                if (message == RELEASE_ALL) releaseAll() else send(message, lastNanos)
            }
        } while (count == BATCH)
        // 音声の出力が途中で切れると、止める音が届かない。
        if (!held.isEmpty && NativeEngine.currentStatus != EngineStatus.PLAYING) releaseAll()
        sender.postDelayed(::sendNext, POLL_MILLIS)
    }

    private fun send(message: Int, nanos: Long) {
        if (!held.track(message)) return
        for (receiver in receivers) receiver.sendMessage(message, nanos)
    }

    private fun releaseAll() {
        for (message in held.releases()) send(message, releaseNanos())
    }

    /** 先の時刻を付けて送ってある音より、必ず後にする。 */
    private fun releaseNanos() = maxOf(lastNanos, System.nanoTime()) + 1

    private data class Input(val deviceId: Int, val port: Int, val name: String)

    /** 受け口が 2 つ以上ある機器は、音源につながるものがどれか分からないので、番号を付けて分ける。 */
    private fun MidiDeviceInfo.inputs() = List(inputPortCount) { port ->
        Input(id, port, if (inputPortCount == 1) name else "$name (${port + 1})")
    }

    private class Connection {
        var device: MidiDevice? = null
        var port: MidiInputPort? = null
    }
}

private val MidiDeviceInfo.name: String
    get() = properties.getString(MidiDeviceInfo.PROPERTY_NAME)
        ?: properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
        ?: "MIDI $id"

private fun MidiReceiver.sendMessage(message: Int, nanos: Long) {
    val bytes = byteArrayOf(message.toByte(), (message shr 8).toByte(), (message shr 16).toByte())
    try {
        send(bytes, 0, bytes.size, nanos)
    } catch (_: IOException) {
        // 機器が外れた。まもなく onDeviceRemoved が呼ばれて片付く。
    }
}

private fun java.io.Closeable.closeQuietly() = try {
    close()
} catch (_: IOException) {
    // すでに外れている。
}

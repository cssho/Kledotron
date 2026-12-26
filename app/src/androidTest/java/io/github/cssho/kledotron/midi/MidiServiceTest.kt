package io.github.cssho.kledotron.midi

import android.content.Intent
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.test.platform.app.InstrumentationRegistry
import io.github.cssho.kledotron.MainActivity
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ほかのアプリと同じ手順で「KLEDOTRON」の MIDI 機器を開き、音が届くことを確かめる。
 *
 * connectedAndroidTest はアプリとそのデータを消すので、使わない。手順は CLAUDE.md にある。
 */
class MidiServiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun anotherAppReceivesTheNotesAndNothingKeepsRinging() {
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        assertTrue("the screen is off", context.getSystemService(PowerManager::class.java).isInteractive)
        val manager = context.getSystemService(MidiManager::class.java)
        @Suppress("DEPRECATION")
        val info = manager.devices.single {
            it.type == MidiDeviceInfo.TYPE_VIRTUAL &&
                it.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT) == "KLEDOTRON"
        }
        val opened = CompletableFuture<MidiDevice>()
        manager.openDevice(info, { opened.complete(it) }, Handler(Looper.getMainLooper()))
        val device = opened.get(5, TimeUnit.SECONDS)
        val port = checkNotNull(device.openOutputPort(0))
        val messages = Collections.synchronizedList(mutableListOf<List<Int>>())
        port.connect(object : MidiReceiver() {
            override fun onSend(bytes: ByteArray, offset: Int, count: Int, timestamp: Long) {
                bytes.slice(offset until offset + count).map { it.toInt() and 0xFF }.chunked(3).forEach(messages::add)
            }
        })
        // 長く調べる時は、am instrument に -e seconds 90 のように渡す。
        val seconds = InstrumentationRegistry.getArguments().getString("seconds")?.toLong() ?: 6
        Thread.sleep(seconds * 1000)
        // 画面を離れると演奏が止まり、鳴っていた音も全部止まる。
        instrumentation.runOnMainSync { activity.finish() }
        Thread.sleep(2000)
        port.close()
        device.close()

        val held = mutableSetOf<Pair<Int, Int>>()
        val heard = mutableSetOf<Pair<Int, Int>>()
        messages.toList().forEachIndexed { index, (status, note, velocity) ->
            val key = (status and 0x0F) to note
            if (status and 0xF0 == 0x90) {
                assertTrue("message $index is broken", note > 0 && velocity > 0)
                assertTrue("message $index repeats a note", held.add(key))
                heard += key
            } else if (!held.remove(key)) {
                // 受け取り始める前から鳴っていた音は、止める方だけが届く。
                assertTrue("message $index stops a silent note", heard.add(key))
            }
        }
        android.util.Log.i("Kledotron", "received ${messages.size} messages")
        assertTrue("${messages.size} messages", messages.size > 20)
        assertEquals(emptySet<Pair<Int, Int>>(), held)
    }
}

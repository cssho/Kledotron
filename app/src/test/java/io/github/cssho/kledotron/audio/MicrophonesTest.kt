package io.github.cssho.kledotron.audio

import io.github.cssho.kledotron.audio.MicrophoneOption.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MicrophonesTest {
    private val builtIn = MicrophoneOption.of(Kind.BUILT_IN)
    private val usb = MicrophoneOption.of(Kind.USB, "Mic A")

    @Test
    fun optionsAreAutomaticFirstWithoutDuplicates() {
        // 端末のマイクは、場所の違うものが 2 つ届くことがある。
        val options = microphoneOptions(listOf(usb, builtIn, builtIn), "")
        assertEquals(listOf(MicrophoneOption.AUTO, builtIn, usb), options)
    }

    @Test
    fun aChosenMicrophoneStaysInTheListWhileDisconnected() {
        for (option in listOf(usb, MicrophoneOption.of(Kind.WIRED), builtIn)) {
            val missing = microphoneOptions(emptyList(), option.key).last()
            assertEquals(option.copy(isConnected = false), missing)
            assertEquals(option, microphoneOptions(listOf(option), option.key).last())
        }
        assertFalse(MicrophoneOption.remembered(usb.key).isConnected)
        assertEquals(listOf(MicrophoneOption.AUTO), microphoneOptions(emptyList(), "unknown"))
    }
}

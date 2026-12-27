package io.github.cssho.kledotron.cast

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamServerTest {
    private val opening = wavOpening(48_000)
    private val picture = ByteArray(300_000) { (it * 31).toByte() }
    private val server = StreamServer(InetAddress.getLoopbackAddress(), "audio/wav", "wav", opening, picture)

    @After
    fun close() = server.close()

    private fun open(url: String = server.url) =
        (URL(url).openConnection() as HttpURLConnection).apply { readTimeout = 3_000 }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000
        while (!condition()) {
            assertTrue("timed out", System.nanoTime() < deadline)
            Thread.sleep(5)
        }
    }

    private fun InputStream.take(count: Int) = ByteArray(count).also { bytes ->
        var read = 0
        while (read < count) read += read(bytes, read, count - read).also { check(it > 0) }
    }

    @Test
    fun everyListenerHearsTheSameSoundInOrder() {
        val streams = List(2) { open().also { assertEquals("audio/wav", it.contentType) }.inputStream }
        waitFor { server.listenerCount == 2 }
        val chunks = List(50) { index -> ByteArray(index * 7 + 1) { (index + it).toByte() } }
        chunks.forEach(server::send)
        val wanted = opening + chunks.reduce(ByteArray::plus)
        for (stream in streams) assertArrayEquals(wanted, stream.take(wanted.size))
    }

    @Test
    fun onlyTheSecretAddressAnswers() {
        assertEquals(404, open(server.url.substringBeforeLast('/') + "/").responseCode)
        assertEquals(404, open(server.url.replace(".wav", "0.wav")).responseCode)
        assertEquals(405, open().apply { requestMethod = "DELETE" }.responseCode)
        assertEquals(200, open().apply { requestMethod = "HEAD" }.responseCode)
        assertEquals(0, server.listenerCount)
    }

    @Test
    fun thePictureIsServedWholeWhileTheSoundGoesOn() {
        open().inputStream
        waitFor { server.listenerCount == 1 }
        val got = open(server.pictureUrl)
        assertEquals("image/png", got.contentType)
        assertEquals(picture.size, got.contentLength)
        assertArrayEquals(picture, got.inputStream.readBytes())
        assertEquals(1, server.listenerCount)
    }

    @Test
    fun brokenRequestsDoNotStopTheServer() {
        val address = URL(server.url)
        for (request in listOf("\r\n\r\n", "GET\r\n\r\n", "x".repeat(10_000))) {
            Socket(address.host, address.port).use {
                try {
                    it.getOutputStream().write(request.toByteArray())
                } catch (_: IOException) {
                    // 長すぎる要求は、送り終える前に切られる。
                }
            }
        }
        assertEquals(200, open().responseCode)
    }

    @Test
    fun aListenerThatStopsReadingIsDroppedWithoutHoldingUpTheSound() {
        val stuck = open().inputStream
        waitFor { server.listenerCount == 1 }
        val chunk = ByteArray(16_384)
        val start = System.nanoTime()
        repeat(4_000) { server.send(chunk) }
        assertTrue(System.nanoTime() - start < 2_000_000_000)
        waitFor { server.listenerCount == 0 }
        stuck.close()
    }

    @Test
    fun closingEndsEveryStream() {
        val stream = open().inputStream
        waitFor { server.listenerCount == 1 }
        stream.take(opening.size)
        server.close()
        assertTrue(runCatching { stream.read() }.getOrDefault(-1) == -1)
    }
}

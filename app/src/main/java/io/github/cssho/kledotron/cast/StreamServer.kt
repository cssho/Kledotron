package io.github.cssho.kledotron.cast

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 受け取る側が遅い時に、ためておくまとまりの数。あふれたら、その相手への配信をやめる。 */
private const val MAX_WAITING = 512
private const val MAX_LISTENERS = 4
private const val MAX_HEADER_LINES = 64
private const val MAX_LINE = 4096
private const val REQUEST_TIMEOUT_MILLIS = 5_000

/**
 * 演奏中の音を、同じネットワークの機器へ配る、小さな HTTP サーバー。
 *
 * @param address 待ち受けるアドレス。ほかのネットワークからは届かない。
 * @param opening 音の前に送る、形式を書いた部分。
 * @param picture 機器の画面に出す PNG。
 */
class StreamServer(
    private val address: InetAddress,
    private val contentType: String,
    extension: String,
    private val opening: ByteArray,
    private val picture: ByteArray,
) : Closeable {
    private val socket = ServerSocket(0, MAX_LISTENERS, address)
    private val listeners = CopyOnWriteArrayList<Listener>()

    // 同じネットワークのほかの人に、推測で聞かれないようにする。
    private val secret = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("", prefix = "/") { "%02x".format(it) }
    private val path = "$secret.$extension"
    private val picturePath = "$secret.png"
    private val root = "http://${address.hostAddress}:${socket.localPort}"
    val url = root + path
    val pictureUrl = root + picturePath

    /** 今、音を受け取っている相手の数。 */
    val listenerCount get() = listeners.size

    init {
        thread(name = "cast-server", isDaemon = true) {
            while (!socket.isClosed) {
                try {
                    val client = socket.accept()
                    thread(name = "cast-client", isDaemon = true) { answer(client) }
                } catch (_: IOException) {
                    // 閉じた時も、ここに来る。
                }
            }
        }
    }

    /** 全員に送る。相手が遅くても待たない。 */
    fun send(chunk: ByteArray) {
        for (listener in listeners) {
            if (!listener.waiting.offer(chunk)) listener.close()
        }
    }

    override fun close() {
        socket.close()
        listeners.forEach(Listener::close)
    }

    private fun answer(client: Socket) {
        try {
            client.use {
                client.soTimeout = REQUEST_TIMEOUT_MILLIS
                client.tcpNoDelay = true
                val reader = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val request = readLine(reader)?.split(' ') ?: return
                val hasEnded = (1..MAX_HEADER_LINES).any { readLine(reader).isNullOrEmpty() }
                if (hasEnded) respond(client, request)
            }
        } catch (_: IOException) {
            // 相手が切った。
        }
    }

    private fun respond(client: Socket, request: List<String>) {
        val output = client.getOutputStream()
        val (method, target) = request + listOf("", "")
        val status = when {
            method != "GET" && method != "HEAD" -> "405 Method Not Allowed"
            target == picturePath -> "200 OK"
            target != path -> "404 Not Found"
            listeners.size >= MAX_LISTENERS -> "503 Service Unavailable"
            else -> "200 OK"
        }
        val isFound = status.startsWith("200")
        val isPicture = isFound && target == picturePath
        val isStream = isFound && !isPicture
        // 終わりの決まっていない音なので、長さは書かず、小分けにして送る。
        val isChunked = request.getOrNull(2) != "HTTP/1.0"
        val headers = buildString {
            append("HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            if (isStream) {
                append("Content-Type: $contentType\r\n")
                if (isChunked) append("Transfer-Encoding: chunked\r\n")
            } else {
                if (isPicture) append("Content-Type: image/png\r\n")
                append("Content-Length: ${if (isPicture) picture.size else 0}\r\n")
            }
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.ISO_8859_1))
        if (isPicture && method == "GET") output.write(picture)
        output.flush()
        if (isStream && method == "GET") stream(client, output, isChunked)
    }

    private fun stream(client: Socket, output: OutputStream, isChunked: Boolean) {
        val listener = Listener(client)
        listeners += listener
        try {
            var chunk: ByteArray? = opening
            while (!client.isClosed && !socket.isClosed) {
                if (chunk != null && chunk.isNotEmpty()) {
                    if (isChunked) output.write("${chunk.size.toString(16)}\r\n".toByteArray())
                    output.write(chunk)
                    if (isChunked) output.write("\r\n".toByteArray())
                    output.flush()
                }
                chunk = listener.waiting.poll(1, TimeUnit.SECONDS)
            }
        } finally {
            listeners -= listener
        }
    }

    private class Listener(private val client: Socket) : Closeable {
        val waiting = ArrayBlockingQueue<ByteArray>(MAX_WAITING)

        override fun close() = client.close()
    }
}

/** 際限なく長い行で、メモリを使い切らないように読む。 */
private fun readLine(reader: BufferedReader): String? {
    val line = StringBuilder()
    while (true) {
        when (val char = reader.read()) {
            -1 -> return null
            '\n'.code -> return line.toString().removeSuffix("\r")
            else -> line.append(char.toChar())
        }
        if (line.length > MAX_LINE) throw IOException("the request line is too long")
    }
}

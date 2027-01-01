package io.github.cssho.kledotron.songs

import java.io.File
import java.io.IOException

/** 配信で受け取った曲と、その曲が使う音の置き場所。使う人のパッチとは分ける。 */
class SongStore(private val folder: File) {
    private val sounds = File(folder, "samples")

    /** 受け取った順。同じ時に受け取った曲は、一覧の順。 */
    fun names(): List<String> = readBytes(File(folder, ORDER))?.decodeToString()?.lines().orEmpty().filter { file(it).exists() }

    fun read(name: String): String? = if (isSafeName(name)) readBytes(file(name))?.decodeToString() else null

    fun write(name: String, text: String) {
        write(file(name), text.encodeToByteArray())
        val order = names()
        if (name !in order) write(File(folder, ORDER), (order + name).joinToString("\n").encodeToByteArray())
    }

    fun readSample(name: String): ByteArray? = if (isSafeName(name)) readBytes(sample(name)) else null

    fun writeSample(name: String, bytes: ByteArray) = write(sample(name), bytes)

    private fun file(name: String) = File(folder, "$name.json")

    private fun sample(name: String) = File(sounds, "$name.wav")

    private fun readBytes(file: File): ByteArray? = try {
        file.takeIf { it.exists() }?.readBytes()
    } catch (_: IOException) {
        null
    }

    /** 途中で止まっても、前の中身が残るように書く。 */
    private fun write(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) throw IOException("could not write ${file.name}")
    }

    private companion object {
        const val ORDER = "order.txt"
    }
}

private val SAFE_NAME = Regex("[a-z0-9][a-z0-9_-]{0,39}")

/** ファイル名に使ってよいか。サーバーの一覧から読んだ名前で、よそのファイルに触れないようにする。 */
internal fun isSafeName(name: String) = SAFE_NAME.matches(name)

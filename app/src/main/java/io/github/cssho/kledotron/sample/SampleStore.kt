package io.github.cssho.kledotron.sample

import android.content.res.AssetManager
import android.util.Log
import io.github.cssho.kledotron.audio.NativeEngine
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutorService

/**
 * 録った音とファイルの音の置き場所。アプリの中だけに置く。
 *
 * @param received 配信で受け取った曲の音。なければ null。
 */
class SampleStore(
    private val assets: AssetManager,
    private val folder: File,
    private val worker: ExecutorService,
    private val received: (String) -> ByteArray?,
) {
    private var prepared = emptyList<String>()

    /** 書いて、その名前を返す。書けなければ null。 */
    fun add(pcm: Pcm): String? {
        val name = UUID.randomUUID().toString()
        val file = file(name)
        return try {
            folder.mkdirs()
            file.writeBytes(pcm.toWav())
            NativeEngine.loadSample(name, pcm.samples, pcm.rate)
            name
        } catch (error: IOException) {
            Log.w("Kledotron", "sample could not be saved", error)
            file.delete()
            null
        }
    }

    /** 見つからないか、壊れていれば null。画面のスレッドでは呼ばない。 */
    fun read(name: String): Pcm? = try {
        val file = file(name)
        Pcm.fromWav(if (file.exists()) file.readBytes() else received(name) ?: assets.open("samples/$name$SUFFIX").use { it.readBytes() })
    } catch (_: IOException) {
        null
    }

    /** パッチが使う音を、エンジンに渡しておく。画面のスレッドから呼ぶ。 */
    fun prepare(names: List<String>) {
        if (names == prepared) return
        prepared = names
        if (names.isEmpty()) return
        worker.execute {
            for (name in names) {
                if (!NativeEngine.keepSample(name)) read(name)?.let { NativeEngine.loadSample(name, it.samples, it.rate) }
            }
        }
    }

    /** どのパッチからも使われていない音を消す。[used] は、使われている名前。 */
    fun sweep(used: Set<String>) {
        val unused = folder.listFiles().orEmpty().filter { it.name.endsWith(SUFFIX) && it.name.removeSuffix(SUFFIX) !in used }
        if (unused.isNotEmpty()) worker.execute { unused.forEach { it.delete() } }
    }

    private fun file(name: String) = File(folder, name + SUFFIX)

    private companion object {
        const val SUFFIX = ".wav"
    }
}

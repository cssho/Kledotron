package io.github.cssho.kledotron.songs

import io.github.cssho.kledotron.patch.songInfo
import io.github.cssho.kledotron.sample.Pcm
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val FEED_LIMIT = 512 * 1024
private const val SONG_LIMIT = 64 * 1024
private const val SAMPLE_LIMIT = 2 * 1024 * 1024
private const val TIMEOUT_MILLIS = 15_000

/** 届いた曲。[isNew] でなければ、前からある曲の手直し。 */
data class Arrival(val song: FeedSong, val isNew: Boolean)

data class Delivery(val arrivals: List<Arrival>, val needsNewerApp: List<String>)

/**
 * 新しい曲をサーバーから受け取る。
 *
 * @param fetch サーバーからの相対の場所と、大きさの上限を渡して、中身を受け取る。
 * @param held その曲の、持っている版。
 * @param accepts このアプリのエンジンで鳴らせるか。
 * @param onSkip 受け取れなかったものの名前と理由を渡す。
 */
class SongDelivery(
    private val store: SongStore,
    private val app: Int,
    private val fetch: (String, Int) -> ByteArray,
    private val held: (String) -> Int,
    private val accepts: (String) -> Boolean,
    private val onSkip: (String, IOException) -> Unit,
) {
    /** 画面のスレッドでは呼ばない。一覧が取れなければ null。1 曲が失敗しても、ほかの曲は受け取る。 */
    fun refresh(): Delivery? {
        val feed = attempt("list") { readFeed(fetch("index.json", FEED_LIMIT).decodeToString()) } ?: return null
        val plan = planFeed(feed, app, held)
        return Delivery(
            plan.downloads.mapNotNull { song ->
                val isNew = held(song.id) == 0
                attempt(song.id) { receive(song) }?.let { Arrival(song, isNew) }
            },
            plan.needsNewerApp,
        )
    }

    private fun receive(song: FeedSong): FeedSong {
        val text = fetchChecked(song.file, SONG_LIMIT).decodeToString()
        val info = songInfo(text)
        if (info?.revision != song.revision || info.minApp != song.minApp) throw IOException("does not match the list")
        if (!accepts(text)) throw IOException("cannot be played")
        // 曲だけが先に見えて、音が欠けることのないように、音を先に置く。
        for (sample in song.samples) {
            if (store.readSample(sample.name)?.let(::sha256) == sample.sha256) continue
            val bytes = fetchChecked(sample, SAMPLE_LIMIT)
            Pcm.fromWav(bytes) ?: throw IOException("${sample.name} is not a sound")
            store.writeSample(sample.name, bytes)
        }
        store.write(song.id, text)
        return song
    }

    private fun fetchChecked(file: FeedFile, limit: Int): ByteArray =
        fetch(file.path, limit).also { if (sha256(it) != file.sha256) throw IOException("${file.path} is damaged") }

    private fun <T> attempt(what: String, work: () -> T?): T? = try {
        work()
    } catch (error: IOException) {
        onSkip(what, error)
        null
    }
}

internal fun sha256(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** [base] の下のファイルを読む。 */
fun fetchFrom(base: String): (String, Int) -> ByteArray = { path, limit ->
    val connection = URL(base + path).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        // 省くと、Android が機種名を送る。
        connection.setRequestProperty("User-Agent", "KLEDOTRON")
        if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
        connection.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
                if (out.size() > limit) throw IOException("$path is too large")
            }
            out.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
}

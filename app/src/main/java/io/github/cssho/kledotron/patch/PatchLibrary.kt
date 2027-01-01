package io.github.cssho.kledotron.patch

import android.content.res.AssetManager
import android.util.AtomicFile
import io.github.cssho.kledotron.songs.SongStore
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 選べるパッチ。[id] は保存に使うので変えない。
 *
 * @param color パッチの色。null なら、キーの [root] から決める。
 */
data class PatchEntry(
    val id: String,
    val name: String,
    val isPreset: Boolean,
    val color: Int?,
    val root: Int,
    val tempo: Float,
)

/** パッチの置き場所。テストで差し替えられるように、読み書きだけを切り出す。 */
interface PatchFiles {
    fun readPreset(name: String): String

    /** 配信で受け取った曲。 */
    fun receivedSongs(): List<String> = emptyList()

    fun readReceived(name: String): String? = null

    fun userFiles(): List<String>

    fun readUser(name: String): String?

    /** 書けたかどうかを返す。途中で失敗しても、前の中身は残る。 */
    fun writeUser(name: String, text: String): Boolean

    fun deleteUser(name: String)
}

/** 内蔵プリセットと、ユーザーが保存したパッチ。 */
class PatchLibrary(private val files: PatchFiles, private val knownSources: Set<String>) {
    fun entries(): List<PatchEntry> {
        val presets = (PRESETS + files.receivedSongs()).distinct().mapNotNull { song -> entry(presetId(song)) }
        val own = files.userFiles().mapNotNull { file -> entry(USER_PREFIX + file) }
        return presets + own.sortedBy { it.name }
    }

    fun load(id: String): Patch? {
        val text = when {
            id.startsWith(PRESET_PREFIX) -> newestSong(id.removePrefix(PRESET_PREFIX))
            id.startsWith(USER_PREFIX) -> files.readUser(id.removePrefix(USER_PREFIX))
            else -> null
        }
        return text?.let { patchFromJson(it, knownSources) }
    }

    /** その曲の、今持っている版。持っていなければ 0。 */
    fun revisionOf(song: String): Int = infoOf(song)?.revision ?: 0

    fun infoOf(song: String): SongInfo? = newestSong(song)?.let(::songInfo)

    /** 内蔵と配信の両方にあれば、新しい方。同じなら内蔵。 */
    private fun newestSong(song: String): String? =
        listOfNotNull(if (song in PRESETS) files.readPreset(song) else null, files.readReceived(song))
            .maxByOrNull { songInfo(it)?.revision ?: 0 }
            ?.also { text -> songInfo(text)?.let { learnNames(it.english) } }

    /** 新しいパッチとして保存し、その ID を返す。書けなければ null。 */
    fun add(patch: Patch): String? {
        val id = USER_PREFIX + UUID.randomUUID()
        return id.takeIf { overwrite(id, patch) }
    }

    /** 内蔵プリセットは上書きできない。 */
    fun overwrite(id: String, patch: Patch): Boolean =
        id.startsWith(USER_PREFIX) && files.writeUser(id.removePrefix(USER_PREFIX), patch.toJson())

    fun delete(id: String) {
        if (id.startsWith(USER_PREFIX)) files.deleteUser(id.removePrefix(USER_PREFIX))
    }

    /** 自分のパッチが使う音の名前。読めないパッチがあれば、消してはいけない音が分からないので null。 */
    fun usedSamples(): Set<String>? =
        files.userFiles().flatMapTo(mutableSetOf()) { load(USER_PREFIX + it)?.sampleNames ?: return null }

    private fun entry(id: String): PatchEntry? =
        load(id)?.let {
            val theory = Theory.from(it.sound)
            PatchEntry(id, it.name, id.startsWith(PRESET_PREFIX), it.color, theory.root, theory.tempo)
        }

    companion object {
        private const val PRESET_PREFIX = "preset:"
        private const val USER_PREFIX = "user:"

        /** 一覧に出す順。先頭が、初めて起動した時に鳴る曲。 */
        val PRESETS = listOf("neon", "dawn", "circuit", "drift", "crown", "outage", "street", "window", "march", "roar", "garden", "shore", "sunny", "alley", "ballroom")
        val FIRST = presetId(PRESETS.first())

        fun presetId(song: String) = PRESET_PREFIX + song
    }
}

class AndroidPatchFiles(private val assets: AssetManager, private val folder: File, private val songs: SongStore) : PatchFiles {
    override fun readPreset(name: String): String =
        assets.open("presets/$name.json").bufferedReader().use { it.readText() }

    override fun receivedSongs() = songs.names()

    override fun readReceived(name: String) = songs.read(name)

    override fun userFiles(): List<String> =
        folder.list().orEmpty().filter { it.endsWith(SUFFIX) }.map { it.removeSuffix(SUFFIX) }

    override fun readUser(name: String): String? = try {
        file(name).readFully().decodeToString()
    } catch (_: IOException) {
        null
    }

    override fun writeUser(name: String, text: String): Boolean {
        folder.mkdirs()
        val file = file(name)
        return try {
            val stream = file.startWrite()
            try {
                stream.write(text.encodeToByteArray())
                file.finishWrite(stream)
                true
            } catch (_: IOException) {
                file.failWrite(stream)
                false
            }
        } catch (_: IOException) {
            false
        }
    }

    override fun deleteUser(name: String) = file(name).delete()

    private fun file(name: String) = AtomicFile(File(folder, name + SUFFIX))

    private companion object {
        const val SUFFIX = ".json"
    }
}

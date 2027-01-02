package io.github.cssho.kledotron.songs

import android.content.SharedPreferences
import androidx.annotation.ArrayRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.cssho.kledotron.R
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** アプリの版ごとの更新内容。[songs] は、その版で内蔵に加わった曲。 */
class Release(val code: Int, val name: String, val songs: List<String>, @ArrayRes val changes: Int)

/** 新しい順。版を上げる時に、先頭へ足す。 */
val RELEASES = listOf(
    Release(4, "0.1.3", emptyList(), R.array.release_4),
    Release(3, "0.1.2", listOf("alley"), R.array.release_3),
)

/** 更新内容に出す、届いた曲。 */
data class NewsSong(val id: String, val isNew: Boolean)

/** 更新内容を、どこまで見たか。 */
interface NewsMemory {
    /** 最後に更新内容を見た、アプリの版。まだなければ 0。 */
    var seenApp: Int
    var songs: String?

    /** 届いたのに、まだ見せていないか。見せる前にアプリを閉じても、次に見せる。 */
    var isUnseen: Boolean

    /** アプリの更新が要ると、もう知らせた曲。起動のたびに知らせないため。 */
    var toldSongs: Set<String>
}

class NewsPreferences(private val preferences: SharedPreferences) : NewsMemory {
    override var seenApp: Int
        get() = preferences.getInt("seen_app", 0)
        set(value) = preferences.edit { putInt("seen_app", value) }
    override var songs: String?
        get() = preferences.getString("songs", null)
        set(value) = preferences.edit { putString("songs", value) }
    override var isUnseen: Boolean
        get() = preferences.getBoolean("unseen", false)
        set(value) = preferences.edit { putBoolean("unseen", value) }
    override var toldSongs: Set<String>
        get() = preferences.getStringSet("told", null)?.toSet().orEmpty()
        set(value) = preferences.edit { putStringSet("told", value) }
}

/** 新しい曲と、アプリの変更。画面のスレッドで使う。 */
class News(private val memory: NewsMemory, app: Int, wasUpdated: Boolean) {
    /** 新しい順。 */
    var songs by mutableStateOf(readSongs(memory.songs))
        private set

    /** アプリを更新すると遊べる曲。 */
    var needsNewerApp by mutableStateOf(emptyList<String>())
        private set

    /** まだ見せていない更新内容があるか。 */
    var isUnseen by mutableStateOf(memory.isUnseen || memory.seenApp < app && (memory.seenApp > 0 || wasUpdated))
        private set

    /** 初めて入れた時。この時に届いた曲は、はじめからある曲と同じなので知らせない。 */
    private val isFresh = memory.seenApp == 0 && !wasUpdated

    private val current = app

    init {
        if (isFresh) memory.seenApp = app
    }

    fun add(delivery: Delivery) {
        needsNewerApp = delivery.needsNewerApp
        if (isFresh) return
        val arrived = delivery.arrivals.map { NewsSong(it.song.id, it.isNew) }
        if (arrived.isNotEmpty()) {
            val ids = arrived.map { it.id }.toSet()
            songs = (arrived + songs.filter { it.id !in ids }).take(MAX_SONGS)
            memory.songs = writeSongs(songs)
        }
        if (arrived.isNotEmpty() || (needsNewerApp - memory.toldSongs).isNotEmpty()) {
            isUnseen = true
            memory.isUnseen = true
        }
    }

    fun see() {
        isUnseen = false
        memory.isUnseen = false
        memory.seenApp = current
        memory.toldSongs += needsNewerApp
    }

    /** [release] で加わった曲のうち、先に配信で届いていないもの。 */
    fun newSongsIn(release: Release) = release.songs.filter { id -> songs.none { it.id == id } }

    private companion object {
        const val MAX_SONGS = 20
    }
}

private fun writeSongs(songs: List<NewsSong>) = JSONArray(
    songs.map { JSONObject().put("id", it.id).put("new", it.isNew) },
).toString()

private fun readSongs(json: String?): List<NewsSong> = try {
    val items = JSONArray(json ?: "[]")
    (0 until items.length()).map(items::getJSONObject).map {
        NewsSong(it.getString("id"), it.getBoolean("new"))
    }
} catch (_: JSONException) {
    emptyList()
}

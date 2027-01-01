package io.github.cssho.kledotron.songs

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** サーバーにあるファイル。[sha256] が違えば使わない。 */
data class FeedFile(val name: String, val path: String, val sha256: String)

/** 配信の一覧の 1 行。同じ曲でも、版ごとに 1 行ある。 */
data class FeedSong(
    val id: String,
    val revision: Int,
    val minApp: Int,
    val title: String,
    val file: FeedFile,
    val samples: List<FeedFile>,
)

/** 今のアプリでできること。 */
data class FeedPlan(val downloads: List<FeedSong>, val needsNewerApp: List<String>)

private const val FORMAT = 1

/** 壊れているか、読み方を知らない形なら null。 */
fun readFeed(json: String): List<FeedSong>? = try {
    val root = JSONObject(json)
    if (root.getInt("format") != FORMAT) null else root.getJSONArray("songs").objects().map(::readSong)
} catch (_: JSONException) {
    null
}

private fun readSong(item: JSONObject): FeedSong {
    val id = item.getString("id").checked()
    return FeedSong(
        id,
        item.getInt("revision"),
        item.getInt("min_app"),
        item.getString("title"),
        FeedFile(id, "$id-${item.getInt("revision")}.json", item.getString("sha256")),
        (item.optJSONArray("samples") ?: JSONArray()).objects().map {
            val name = it.getString("name").checked()
            FeedFile(name, "samples/$name.wav", it.getString("sha256"))
        },
    )
}

private fun String.checked() = also { if (!isSafeName(it)) throw JSONException("bad name") }

private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

/**
 * 受け取る曲を選ぶ。曲ごとに、[app] で鳴らせる一番新しい版だけを受け取る。
 *
 * @param held その曲の、持っている版。持っていなければ 0。
 */
fun planFeed(songs: List<FeedSong>, app: Int, held: (String) -> Int): FeedPlan {
    val byId = songs.groupBy { it.id }
    return FeedPlan(
        byId.values.mapNotNull { versions ->
            versions.filter { it.minApp <= app }.maxByOrNull { it.revision }?.takeIf { it.revision > held(it.id) }
        },
        byId.values.filter { versions -> versions.none { it.minApp <= app } && held(versions.first().id) == 0 }
            .map { versions -> versions.maxBy { it.revision }.title },
    )
}

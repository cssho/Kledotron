package io.github.cssho.kledotron.patch

import org.json.JSONException
import org.json.JSONObject

/**
 * 曲のファイルに付ける、配るための情報。
 *
 * @param revision 直すたびに 1 つ増やす。
 * @param minApp この曲を鳴らせる、いちばん古いアプリの `versionCode`。
 * @param english 曲名とつまみ名の英語。
 * @param note 更新内容に出す一言。手直しした時は、何を直したか。
 */
data class SongInfo(val revision: Int, val minApp: Int, val english: Map<String, String>, val note: Note)

data class Note(val ja: String, val en: String) {
    fun inLanguage(language: String) = if (language == "ja") ja else en
}

fun songInfo(json: String): SongInfo? = try {
    val root = JSONObject(json)
    val names = root.optJSONObject("english") ?: JSONObject()
    val note = root.optJSONObject("note") ?: JSONObject()
    SongInfo(
        root.getInt("revision"),
        root.getInt("min_app"),
        names.keys().asSequence().associateWith(names::getString),
        Note(note.optString("ja"), note.optString("en")),
    )
} catch (_: JSONException) {
    null
}

package io.github.cssho.kledotron.patch

import java.util.concurrent.ConcurrentHashMap

/**
 * 内蔵のサンプルの英語名。曲名とつまみ名の英語は、曲のファイルの `english` にある。
 *
 * パッチには日本語の名前だけを入れ、見せる時に置き換える。表にない名前は、使う人が付けたものなので変えない。
 * 曲名は、どの言語でも英語で見せる。つまみは、回すと何が変わるかを伝える言葉なので、画面の言語に合わせる。
 */
val SAMPLE_NAMES = mapOf(
    "手拍子" to "Claps", "指パッチン" to "Finger snap", "木" to "Wood", "タム" to "Tom", "ガラス" to "Glass",
    "スクラッチ" to "Scratch", "ホーン" to "Air horn", "声" to "Voice", "オルゴール" to "Music box", "弦" to "String",
    "波" to "Waves", "雨" to "Rain", "たき火" to "Campfire", "レコードのノイズ" to "Vinyl noise",
)

/** 曲を読むたびに足す。受け取った曲の名前も、アプリの版を上げずに見せられるようにするため。 */
private val englishNames = ConcurrentHashMap(SAMPLE_NAMES)

internal fun learnNames(names: Map<String, String>) = englishNames.putAll(names)

/** @param language 今の画面の言語。`R.string.language` の値。 */
fun localName(name: String, language: String): String =
    if (language == "ja") name else englishNames[name] ?: name

fun songName(name: String): String = englishNames[name] ?: name

/** 今の曲名。自分で保存したパッチの名前は、内蔵の曲と同じでも変えない。 */
val PatchHolder.shownName: String get() = if (canOverwrite) patch.name else songName(patch.name)

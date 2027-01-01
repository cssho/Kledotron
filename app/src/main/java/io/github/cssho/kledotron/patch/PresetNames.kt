package io.github.cssho.kledotron.patch

/**
 * 内蔵の曲、つまみ、サンプルの英語名。
 *
 * パッチには日本語の名前だけを入れ、見せる時に置き換える。表にない名前は、使う人が付けたものなので変えない。
 * 曲名は、どの言語でも英語で見せる。つまみは、回すと何が変わるかを伝える言葉なので、画面の言語に合わせる。
 */
val ENGLISH_NAMES = mapOf(
    "ネオン" to "Neon", "きらめき" to "Sparkle", "にぎやかさ" to "Bustle", "奥行き" to "Depth",
    "夜明け" to "Dawn", "光" to "Light", "ささやき" to "Whisper",
    "回路" to "Circuit", "電圧" to "Voltage", "負荷" to "Load", "反響" to "Echoes",
    "漂流" to "Drift", "潮位" to "Tide", "ざわめき" to "Murmur", "深さ" to "Depths",
    "王冠" to "Crown", "玉座" to "Throne", "重さ" to "Weight", "残響" to "Reverb",
    "停電" to "Blackout", "電流" to "Current", "破片" to "Shards", "暗闇" to "Darkness",
    "街角" to "Street Corner", "人だかり" to "Crowd", "夜更け" to "Late Night", "反射" to "Reflections",
    "窓辺" to "Window Seat", "夕暮れ" to "Dusk", "足どり" to "Footsteps", "余韻" to "Afterglow",
    "行進" to "Procession", "歩み" to "Steps", "広間" to "Hall",
    "咆哮" to "Roar", "牙" to "Fangs", "群れ" to "Pack", "洞窟" to "Cavern",
    "石庭" to "Stone Garden", "風" to "Wind", "波紋" to "Ripples", "静けさ" to "Stillness",
    "潮騒" to "Sea Murmur", "波" to "Waves", "歌声" to "Voices", "沖" to "Offshore", "声" to "Voice",
    "日だまり" to "Sunny Spot", "日ざし" to "Sunlight", "ゆらぎ" to "Sway", "こだま" to "Dub Echo",
    "路地裏" to "Back Alley", "煙" to "Haze", "怒り" to "Fury",
    "手拍子" to "Claps", "指パッチン" to "Finger snap", "木" to "Wood", "タム" to "Tom", "ガラス" to "Glass", "スクラッチ" to "Scratch", "ホーン" to "Air horn",
    "オルゴール" to "Music box", "弦" to "String", "雨" to "Rain", "たき火" to "Campfire", "レコードのノイズ" to "Vinyl noise",
)

/** @param language 今の画面の言語。`R.string.language` の値。 */
fun localName(name: String, language: String): String =
    if (language == "ja") name else ENGLISH_NAMES[name] ?: name

fun songName(name: String): String = ENGLISH_NAMES[name] ?: name

/** 今の曲名。自分で保存したパッチの名前は、内蔵の曲と同じでも変えない。 */
val PatchHolder.shownName: String get() = if (canOverwrite) patch.name else songName(patch.name)

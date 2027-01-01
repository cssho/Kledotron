package io.github.cssho.kledotron.patch

import org.json.JSONObject

/**
 * アプリに入っている音。`assets/samples` の WAV と同じ名前にする。
 *
 * @param label 日本語の名前。英語は [ENGLISH_NAMES] で置き換える。
 * @param root 音の高さ(MIDI ノート番号)。「歌う」で使う。
 * @param level 初めて入れる時の音量。
 */
enum class BuiltInSample(
    val file: String,
    val label: String,
    val mode: SampleMode,
    private val level: Float,
    private val root: Float? = null,
) {
    CLAP("clap", "手拍子", SampleMode.HIT, 0.5f),
    SNAP("snap", "指パッチン", SampleMode.HIT, 0.5f),
    WOOD("wood", "木", SampleMode.HIT, 0.5f),
    TOM("tom", "タム", SampleMode.HIT, 0.6f),
    GLASS("glass", "ガラス", SampleMode.HIT, 0.4f),
    SCRATCH("scratch", "スクラッチ", SampleMode.HIT, 0.5f),
    HORN("horn", "ホーン", SampleMode.HIT, 0.55f),
    CHOIR("choir", "声", SampleMode.SING, 0.55f, 57f),
    MUSIC_BOX("musicbox", "オルゴール", SampleMode.SING, 0.45f, 72f),
    STRING("pluck", "弦", SampleMode.SING, 0.55f, 64f),
    WAVES("shore", "波", SampleMode.FLOW, 0.35f),
    RAIN("rain", "雨", SampleMode.FLOW, 0.7f),
    FIRE("fire", "たき火", SampleMode.FLOW, 0.65f),
    VINYL("vinyl", "レコードのノイズ", SampleMode.FLOW, 0.65f),
    ;

    /** パッチに入れる。前の音の設定が残っていれば、音量などは引き継ぐ。 */
    fun addTo(sound: String, slot: Int): String {
        val added = JSONObject(withSample(sound, slot, Sample(file, label), SampleShape(0f, 1f, root)))
        val settings = added.getJSONArray("samples").getJSONObject(slot).getJSONObject("sound")
        if (!settings.has("level")) settings.put("level", level.toString().toDouble())
        return withSampleMode(added.toString(), slot, mode)
    }
}

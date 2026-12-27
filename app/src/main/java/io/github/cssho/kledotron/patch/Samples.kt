package io.github.cssho.kledotron.patch

import org.json.JSONArray
import org.json.JSONObject

/** 1 つのパッチに入れられる音の数。Rust 側の `SAMPLES` と合わせる。 */
const val SAMPLE_SLOTS = 2

/** 入れてすぐに聞こえるように、並びが空の時は小節の頭で鳴らす。 */
private const val FIRST_PATTERN = "X..............."

/** 録った音やファイルの音。[name] は保存したファイルの名前で、[label] は画面に出す名前。 */
data class Sample(val name: String, val label: String)

/** パッチの `sound` に入っている音。入っていない所は null。 */
fun samplesOf(sound: String): List<Sample?> {
    val slots = JSONObject(sound).optJSONArray("samples")
    return List(SAMPLE_SLOTS) { index ->
        val slot = slots?.optJSONObject(index)
        slot?.optString("name")?.takeIf { it.isNotEmpty() }?.let { Sample(it, slot.optString("label")) }
    }
}

/** このパッチが使う音の名前。 */
val Patch.sampleNames get() = samplesOf(sound).mapNotNull { it?.name }

/** 音を入れる、または入れ替える。使う範囲だけを [start]〜[end] にし、ほかの設定は引き継ぐ。 */
fun withSample(sound: String, slot: Int, sample: Sample, start: Float, end: Float): String {
    val json = JSONObject(sound)
    val item = json.sampleSlot(slot).put("name", sample.name).put("label", sample.label)
    val settings = item.optJSONObject("sound") ?: JSONObject().also { item.put("sound", it) }
    settings.put("start", start.toString().toDouble()).put("end", end.toString().toDouble())
    val patterns = json.optJSONObject("patterns") ?: JSONObject().also { json.put("patterns", it) }
    val track = Track.ofSample(slot).id
    if (patterns.optString(track).all { it == '.' }) patterns.put(track, FIRST_PATTERN)
    return json.toString()
}

/** 音を外す。並びも消すので、録画のくり返しの長さなどに影響を残さない。 */
fun withoutSample(sound: String, slot: Int): String {
    val json = JSONObject(sound)
    val slots = json.optJSONArray("samples") ?: return sound
    val left = (0 until slots.length()).map { if (it == slot) JSONObject() else slots.getJSONObject(it) }
        .dropLastWhile { it.length() == 0 }
    if (left.isEmpty()) json.remove("samples") else json.put("samples", JSONArray(left))
    json.optJSONObject("patterns")?.remove(Track.ofSample(slot).id)
    return json.toString()
}

/** [slot] 番目の設定。なければ、そこまでを空の設定で埋めて作る。 */
internal fun JSONObject.sampleSlot(slot: Int): JSONObject {
    val slots = optJSONArray("samples") ?: JSONArray().also { put("samples", it) }
    while (slots.length() <= slot) slots.put(JSONObject())
    return slots.getJSONObject(slot)
}

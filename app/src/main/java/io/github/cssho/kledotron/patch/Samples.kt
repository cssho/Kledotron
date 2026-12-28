package io.github.cssho.kledotron.patch

import org.json.JSONArray
import kotlin.math.roundToInt
import org.json.JSONObject

/** 1 つのパッチに入れられる音の数。Rust 側の `SAMPLES` と合わせる。 */
const val SAMPLE_SLOTS = 2

/** 入れてすぐに聞こえるように、並びが空の時は小節の頭で鳴らす。 */
private const val FIRST_PATTERN = "X..............."

/** 音の鳴らし方。[id] は JSON での名前。 */
enum class SampleMode(val id: String) {
    /** リズムの段に合わせて、そのまま鳴らす。 */
    HIT("hit"),

    /** リズムの段に合わせて、コードの音の高さで鳴らす。 */
    SING("sing"),

    /** 拍に合わせず、くり返して流す。 */
    FLOW("flow"),
}

/** 録った音やファイルの音。[name] は保存したファイルの名前で、[label] は画面に出す名前。 */
data class Sample(val name: String, val label: String, val mode: SampleMode = SampleMode.HIT)

/** 使う範囲(0〜1)と、もとの高さ(MIDI ノート番号)。高さが分からない音では null。 */
data class SampleShape(val start: Float, val end: Float, val root: Float? = null)

/** 使う範囲を、これより短くはしない(全体に対する割合)。 */
private const val LEAST_RANGE = 0.01f

/** 8 秒の音でも、1 ミリ秒より細かく決められる桁。 */
private const val RANGE_STEPS = 100_000

/** 使う範囲の始まりか終わりを [to] へ動かした時の値。反対の端は越えない。 */
fun movedEdge(to: Float, otherEdge: Float, isStart: Boolean): Float {
    val limited = if (isStart) {
        to.coerceIn(0f, (otherEdge - LEAST_RANGE).coerceAtLeast(0f))
    } else {
        to.coerceIn((otherEdge + LEAST_RANGE).coerceAtMost(1f), 1f)
    }
    return (limited * RANGE_STEPS).roundToInt() / RANGE_STEPS.toFloat()
}

/** パッチの `sound` に入っている音。入っていない所は null。 */
fun samplesOf(sound: String): List<Sample?> {
    val slots = JSONObject(sound).optJSONArray("samples")
    return List(SAMPLE_SLOTS) { index ->
        val slot = slots?.optJSONObject(index)
        slot?.optString("name")?.takeIf { it.isNotEmpty() }?.let { name ->
            val mode = SampleMode.entries.find { it.id == slot.optString("mode") } ?: SampleMode.HIT
            Sample(name, slot.optString("label"), mode)
        }
    }
}

/** このパッチが使う音の名前。 */
val Patch.sampleNames get() = samplesOf(sound).mapNotNull { it?.name }

/** 音を入れる、または入れ替える。[shape] だけを新しくし、ほかの設定と鳴らし方は引き継ぐ。 */
fun withSample(sound: String, slot: Int, sample: Sample, shape: SampleShape): String {
    val json = JSONObject(sound)
    val item = json.sampleSlot(slot).put("name", sample.name).put("label", sample.label)
    val settings = item.optJSONObject("sound") ?: JSONObject().also { item.put("sound", it) }
    settings.put("start", shape.start.toString().toDouble()).put("end", shape.end.toString().toDouble())
    if (shape.root != null) settings.put("root", shape.root.toString().toDouble()) else settings.remove("root")
    val patterns = json.optJSONObject("patterns") ?: JSONObject().also { json.put("patterns", it) }
    val track = Track.ofSample(slot).id
    if (patterns.optString(track).all { it == '.' }) patterns.put(track, FIRST_PATTERN)
    return json.toString()
}

fun withSampleMode(sound: String, slot: Int, mode: SampleMode): String {
    val json = JSONObject(sound)
    val item = json.sampleSlot(slot)
    if (mode == SampleMode.HIT) item.remove("mode") else item.put("mode", mode.id)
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

package io.github.cssho.kledotron.patch

import org.json.JSONArray
import org.json.JSONObject

const val MAX_CHORDS = 8
const val MAX_STEPS = 32
val TEMPOS = 40..180
const val BEATS_PER_BAR = 4
/** コードの長さ(拍)。 */
val CHORD_BEATS = 1..16 * BEATS_PER_BAR

/** 空の並びの長さ。Rust 側と合わせる。 */
private const val EMPTY_ROW_STEPS = 16
private const val STEPS_PER_BEAT = 4
/** 録画で 1 周とみなす、一番長いステップ数(20 小節)。 */
private const val MOST_LOOP_STEPS = 320

/** スケール。[id] は JSON での名前、[steps] はルートからの半音数。 */
enum class ScaleType(val id: String, val steps: List<Int>) {
    IONIAN("ionian", listOf(0, 2, 4, 5, 7, 9, 11)),
    DORIAN("dorian", listOf(0, 2, 3, 5, 7, 9, 10)),
    PHRYGIAN("phrygian", listOf(0, 1, 3, 5, 7, 8, 10)),
    LYDIAN("lydian", listOf(0, 2, 4, 6, 7, 9, 11)),
    MIXOLYDIAN("mixolydian", listOf(0, 2, 4, 5, 7, 9, 10)),
    AEOLIAN("aeolian", listOf(0, 2, 3, 5, 7, 8, 10)),
    HARMONIC_MINOR("harmonic_minor", listOf(0, 2, 3, 5, 7, 8, 11)),
    MELODIC_MINOR("melodic_minor", listOf(0, 2, 3, 5, 7, 9, 11)),
}

/** メロディの経過音に使う音。[id] は JSON での名前。 */
enum class Melody(val id: String) {
    /** どのコードとも合いやすい 5 音。 */
    SAFE("safe"),
    SCALE("scale"),

    /** 都節音階。 */
    MIYAKO("miyako"),
}

/** 流し続けた時に、時間とともに変わる大きさ。[id] は JSON での名前。 */
enum class Variation(val id: String) {
    OFF("off"),
    SLIGHT("slight"),
    WIDE("wide"),
}

/** スケールに関係なく選べるコードの種類。[id] は JSON での名前。 */
enum class Quality(val id: String, val intervals: List<Int>) {
    MAJOR("maj", listOf(0, 4, 7)),
    MINOR("min", listOf(0, 3, 7)),
    SEVENTH("7", listOf(0, 4, 7, 10)),
    MAJOR_SEVENTH("maj7", listOf(0, 4, 7, 11)),
    MINOR_SEVENTH("m7", listOf(0, 3, 7, 10)),
    HALF_DIMINISHED("m7b5", listOf(0, 3, 6, 10)),
    DIMINISHED("dim", listOf(0, 3, 6)),
    AUGMENTED("aug", listOf(0, 4, 8)),
    SUSPENDED("sus4", listOf(0, 5, 7)),
}

/**
 * 進行の中の 1 つのコード。
 *
 * @param degree 1〜7 の度数。
 * @param tones スケールの音を重ねる数(3〜5)。[quality] がある時は使わない。
 * @param shift ルートを半音でずらす量(-1〜+1)。
 */
data class ChordStep(
    val degree: Int,
    val tones: Int = 3,
    val beats: Int = BEATS_PER_BAR,
    val shift: Int = 0,
    val quality: Quality? = null,
) {
    val isOutsideScale get() = shift != 0 || quality != null
}

/** 楽器ごとの、くり返す並び。[id] は JSON での名前。 */
enum class Track(val id: String) {
    ARPEGGIO("arp"),
    BASS("bass"),
    KICK("kick"),
    SNARE("snare"),
    CLAP("clap"),
    HAT("hat"),
    OPEN_HAT("open_hat"),
    COWBELL("cowbell"),
    SAMPLE_1("sample_1"),
    SAMPLE_2("sample_2"),
    ;

    /** 打楽器ではなく、音の高さを並べるか。 */
    val isPitched get() = this == ARPEGGIO || this == BASS

    /** 録った音やファイルの音を鳴らす段なら、その番号。 */
    val sampleSlot get() = (ordinal - SAMPLE_1.ordinal).takeIf { it >= 0 }

    companion object {
        fun ofSample(slot: Int) = entries[SAMPLE_1.ordinal + slot]
    }
}

/** 1 ステップの中身。JSON に書く文字のまま持つ(アルペジオとベースは音の番号、打楽器は強さ)。 */
typealias Step = String

const val REST: Step = "."

/** ベースの、前の音を伸ばす所。 */
const val HOLD: Step = "-"

/** [SWINGS] は百分率。 */
val SWINGS = 0..50
val BASS_DEGREES = 0..14

/** ベースの 1 音。[degree] はコードのルートからスケールを上がる段数。 */
data class BassNote(val degree: Int, val isFlat: Boolean = false, val slides: Boolean = false) {
    val step: Step get() = (if (slides) "~" else "") + degree + if (isFlat) "b" else ""

    companion object {
        /** 休みと、伸ばす所では null。 */
        fun from(step: Step): BassNote? =
            step.trim('~', 'b').toIntOrNull()?.let { BassNote(it, step.endsWith('b'), step.startsWith('~')) }
    }
}

/** 打楽器のマスをタップした時に変わる順。 */
private val DRUM_CYCLE = listOf(REST, "x", "X", "o")

/** パッチの `sound` のうち、画面で編集するキー、進行、リズム。値の検査は Rust 側が行う。 */
data class Theory(
    val tempo: Float,
    /** 16 分音符の裏を遅らせる割合。 */
    val swing: Float,
    val root: Int,
    val scale: ScaleType,
    val melody: Melody,
    val variation: Variation,
    val chords: List<ChordStep>,
    val rows: Map<Track, List<Step>>,
) {
    fun row(track: Track): List<Step> = rows.getValue(track)

    fun with(track: Track, row: List<Step>) = copy(rows = rows + (track to row))

    fun with(index: Int, chord: ChordStep) = copy(chords = chords.mapIndexed { i, c -> if (i == index) chord else c })

    /** 進行 1 周の長さ(拍)。 */
    val progressionBeats get() = chords.sumOf { it.beats }

    /** 進行とリズムが、そろって頭に戻るまでのステップ数。長くなりすぎる時は、進行だけを数える。 */
    val loopSteps: Int
        get() {
            val progression = progressionBeats * STEPS_PER_BEAT
            val whole = rows.values.filter { it.hits > 0 }.fold(progression) { all, row -> leastCommonMultiple(all, row.size) }
            return if (whole <= MOST_LOOP_STEPS) whole else progression
        }

    /** 曲の頭から数えた [step] で鳴っているコードの番号。 */
    fun chordIndexAt(step: Int): Int {
        var beat = step / STEPS_PER_BEAT % progressionBeats
        return chords.indexOfFirst { chord ->
            beat -= chord.beats
            beat < 0
        }
    }

    /** [sound] のうち、変わった項目だけを書き換える。ほかの項目には触らない。 */
    fun applyTo(sound: String): String {
        val before = from(sound)
        val json = JSONObject(sound)
        if (tempo != before.tempo) json.put("tempo", tempo.toDouble())
        if (swing != before.swing) {
            if (swing > 0f) json.put("swing", swing.toString().toDouble()) else json.remove("swing")
        }
        if (root != before.root) json.put("root", ROOT_IDS[root])
        if (scale != before.scale) json.put("mode", scale.id)
        if (melody != before.melody) {
            if (melody == Melody.SAFE) json.remove("melody") else json.put("melody", melody.id)
        }
        if (variation != before.variation) {
            if (variation == Variation.OFF) json.remove("variation") else json.put("variation", variation.id)
        }
        if (chords != before.chords) json.put("chords", JSONArray(chords.map { it.toJson() }))
        for ((track, row) in rows) {
            if (row == before.row(track)) continue
            val patterns = json.optJSONObject("patterns") ?: JSONObject().also { json.put("patterns", it) }
            if (row == EMPTY_ROW) patterns.remove(track.id) else patterns.put(track.id, row.joinToString(track.separator))
        }
        return json.toString()
    }

    companion object {
        private val ROOT_IDS = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        private val EMPTY_ROW = List(EMPTY_ROW_STEPS) { REST }
        private const val DEFAULT_ARPEGGIO = "0 . 1 . 2 . 3 . 2 . 1 . 2 . 1 ."

        /** 省いてある項目は、Rust 側(patch.rs)と同じ初期値にする。 */
        fun from(sound: String): Theory {
            val json = JSONObject(sound)
            val chords = json.optJSONArray("chords")
            val patterns = json.optJSONObject("patterns")
            return Theory(
                tempo = json.optDouble("tempo", 100.0).toFloat(),
                swing = json.optDouble("swing", 0.0).toFloat(),
                root = ROOT_IDS.indexOf(json.optString("root", "A")).coerceAtLeast(0),
                scale = json.optString("mode").let { id -> ScaleType.entries.find { it.id == id } } ?: ScaleType.AEOLIAN,
                melody = Melody.entries.find { it.id == json.optString("melody") } ?: Melody.SAFE,
                variation = Variation.entries.find { it.id == json.optString("variation") } ?: Variation.OFF,
                chords = if (chords == null) {
                    listOf(ChordStep(degree = 1))
                } else {
                    (0 until chords.length()).map { chordFrom(chords.getJSONObject(it)) }
                },
                rows = Track.entries.associateWith { track ->
                    val default = if (patterns == null && track == Track.ARPEGGIO) DEFAULT_ARPEGGIO else ""
                    val text = patterns?.optString(track.id) ?: default
                    val steps = if (track.isPitched) {
                        text.split(' ').filter { it.isNotEmpty() }
                    } else {
                        text.map { it.toString() }
                    }
                    steps.ifEmpty { EMPTY_ROW }
                },
            )
        }

        private val Track.separator get() = if (isPitched) " " else ""

        private fun chordFrom(json: JSONObject) = ChordStep(
            degree = json.getInt("degree"),
            tones = json.getInt("tones"),
            beats = json.optInt("bars") * BEATS_PER_BAR + json.optInt("beats"),
            shift = json.optInt("shift"),
            quality = Quality.entries.find { it.id == json.optString("quality") },
        )

        private fun ChordStep.toJson() = JSONObject().put("degree", degree).put("tones", tones).also {
            if (beats >= BEATS_PER_BAR) it.put("bars", beats / BEATS_PER_BAR)
            if (beats % BEATS_PER_BAR > 0) it.put("beats", beats % BEATS_PER_BAR)
            if (shift != 0) it.put("shift", shift)
            if (quality != null) it.put("quality", quality.id)
        }
    }
}

/** 打楽器なら強さを順に変え、アルペジオとベースなら鳴らすかどうかを切り替える。 */
fun List<Step>.tapped(track: Track, index: Int, original: List<Step>): List<Step> {
    val step = this[index]
    val next = when {
        !track.isPitched -> DRUM_CYCLE[(DRUM_CYCLE.indexOf(step) + 1) % DRUM_CYCLE.size]
        step != REST -> REST
        // 前のマスの続きの音にする。
        else -> soundsOf(track, original).let { it[take(index).hits % it.size] }
    }
    return mapIndexed { i, s -> if (i == index) next else s }
}

private tailrec fun greatestCommonDivisor(a: Int, b: Int): Int = if (b == 0) a else greatestCommonDivisor(b, a % b)

private fun leastCommonMultiple(a: Int, b: Int) = a / greatestCommonDivisor(a, b) * b

val List<Step>.hits get() = count { it.isHit }

private val Step.isHit get() = this != REST && this != HOLD

/** 並べ直す時に使う音。[original] の、休みでない音を順に使う。 */
private fun soundsOf(track: Track, original: List<Step>): List<Step> =
    original.filter { it.isHit }.ifEmpty { listOf(if (track.isPitched) "0" else "X") }

/** [length] ステップの中に [hits] 回を、できるだけ均等に並べる。true が鳴らす所。 */
fun euclid(length: Int, hits: Int): List<Boolean> = List(length) { it * hits % length < hits }

/** [by] ステップ後ろへずらす。はみ出した分は頭に回る。 */
fun <T> List<T>.rotated(by: Int): List<T> = List(size) { this[(it - by).mod(size)] }

/** 均等な並びから何ステップずれているか。均等な並びでない時と、伸ばす所がある時は null。 */
fun List<Step>.euclidRotation(): Int? {
    if (HOLD in this) return null
    val mask = map { it.isHit }
    val even = euclid(size, hits)
    return indices.firstOrNull { even.rotated(it) == mask }
}

/** 打つ数を変えて、均等に並べ直す。 */
fun List<Step>.withHits(track: Track, hits: Int, original: List<Step>): List<Step> =
    spread(track, size, hits, euclidRotation() ?: 0, original)

/** 長さを変える。均等な並びなら均等なまま、手で変えた並びなら今の形を残す。 */
fun List<Step>.withLength(track: Track, length: Int, original: List<Step>): List<Step> {
    val rotation = euclidRotation()
    return if (rotation != null && hits > 0) {
        spread(track, length, hits.coerceAtMost(length), rotation % length, original)
    } else {
        List(length) { getOrNull(it) ?: original.getOrNull(it) ?: this[it % size] }
    }
}

private fun spread(track: Track, length: Int, hits: Int, rotation: Int, original: List<Step>): List<Step> {
    val sounds = soundsOf(track, original)
    var next = 0
    return euclid(length, hits).map { if (it) sounds[next++ % sounds.size] else REST }.rotated(rotation)
}

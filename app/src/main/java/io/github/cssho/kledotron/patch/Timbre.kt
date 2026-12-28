package io.github.cssho.kledotron.patch

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.cbrt
import kotlin.math.ln
import kotlin.math.pow
import org.json.JSONObject

/**
 * 音色を持つ部分。[id] は JSON での名前。[soloIndex] は、Rust 側の `Part` の番号。
 *
 * @param slot 録った音やファイルの音なら、パッチの中での番号。
 */
enum class TimbrePart(val id: String, val soloIndex: Int?, val slot: Int? = null) {
    PAD("pad", 0),
    ARPEGGIO("arp", 1),
    DRUMS("drums", 2),
    BASS("bass", 3),
    SAMPLE_1("samples", 4, slot = 0),
    SAMPLE_2("samples", 4, slot = 1),
    EFFECTS("effects", null),
    ;

    val canSolo get() = soloIndex != null
}

/** 値の見せ方と、スライダーの目盛りの付け方。 */
enum class TimbreScale {
    /** 0〜1 の割合。 */
    SHARE,

    /** 秒。短い方を細かく動かせる。 */
    SECONDS,

    /** 周波数。高さの感じ方に合わせる。 */
    HERTZ,

    /** 0 から始まる周波数の幅。狭い方を細かく動かせる。 */
    HERTZ_WIDTH,

    /** 半音で持ち、100 倍してセントで見せる。 */
    CENTS,

    /** 値が小さいほど、くせが強い。 */
    RESONANCE,

    /** MIDI ノート番号。1 つずつ変える。 */
    NOTE,

    /** 16 分音符の数。1 つずつ変える。 */
    STEPS,

    /** 半音の数。1 つずつ変える。 */
    SEMITONES,
    ;

    val isStepped get() = this == NOTE || this == STEPS || this == SEMITONES
}

/**
 * 音色の 1 項目。[default]、[min]、[max] は Rust 側(patch.rs)と一致させる。
 *
 * @param id JSON での名前。
 * @param isBasic 「くわしく」を開かなくても見せるか。
 */
enum class TimbreItem(
    val part: TimbrePart,
    val id: String,
    val scale: TimbreScale,
    val default: Float,
    val min: Float,
    val max: Float,
    val isBasic: Boolean = false,
) {
    PAD_LEVEL(TimbrePart.PAD, "level", TimbreScale.SHARE, 0.5f, 0f, 1f, true),
    PAD_CUTOFF(TimbrePart.PAD, "cutoff", TimbreScale.HERTZ, 900f, 80f, 12_000f, true),
    PAD_ATTACK(TimbrePart.PAD, "attack", TimbreScale.SECONDS, 0.8f, 0.01f, 8f, true),
    PAD_RELEASE(TimbrePart.PAD, "release", TimbreScale.SECONDS, 1.5f, 0.05f, 10f, true),
    PAD_SOFT(TimbrePart.PAD, "soft", TimbreScale.SHARE, 0f, 0f, 1f, true),
    PAD_REVERB(TimbrePart.PAD, "reverb", TimbreScale.SHARE, 0.4f, 0f, 1f, true),
    PAD_DAMPING(TimbrePart.PAD, "damping", TimbreScale.RESONANCE, 1.2f, 0.3f, 2f),
    PAD_REGISTER(TimbrePart.PAD, "register", TimbreScale.NOTE, 57f, 48f, 72f),
    PAD_DETUNE(TimbrePart.PAD, "detune", TimbreScale.CENTS, 0.12f, 0f, 0.5f),
    PAD_DELAY(TimbrePart.PAD, "delay", TimbreScale.SHARE, 0f, 0f, 1f),

    ARP_LEVEL(TimbrePart.ARPEGGIO, "level", TimbreScale.SHARE, 0.5f, 0f, 1f, true),
    ARP_CUTOFF(TimbrePart.ARPEGGIO, "cutoff", TimbreScale.HERTZ, 350f, 80f, 12_000f, true),
    ARP_DECAY(TimbrePart.ARPEGGIO, "decay", TimbreScale.SECONDS, 0.25f, 0.03f, 4f, true),
    ARP_SOFT(TimbrePart.ARPEGGIO, "soft", TimbreScale.SHARE, 0f, 0f, 1f, true),
    ARP_DELAY(TimbrePart.ARPEGGIO, "delay", TimbreScale.SHARE, 0.3f, 0f, 1f, true),
    ARP_REVERB(TimbrePart.ARPEGGIO, "reverb", TimbreScale.SHARE, 0.2f, 0f, 1f, true),
    ARP_ATTACK(TimbrePart.ARPEGGIO, "attack", TimbreScale.SECONDS, 0.004f, 0.002f, 1f),
    ARP_SWEEP(TimbrePart.ARPEGGIO, "sweep", TimbreScale.HERTZ_WIDTH, 2600f, 0f, 12_000f),
    ARP_DAMPING(TimbrePart.ARPEGGIO, "damping", TimbreScale.RESONANCE, 1.2f, 0.3f, 2f),
    ARP_REGISTER(TimbrePart.ARPEGGIO, "register", TimbreScale.NOTE, 57f, 45f, 81f),
    ARP_PLUCK(TimbrePart.ARPEGGIO, "pluck", TimbreScale.SHARE, 0f, 0f, 1f, true),
    ARP_SUB(TimbrePart.ARPEGGIO, "sub", TimbreScale.SHARE, 0f, 0f, 1f),
    ARP_WIDTH(TimbrePart.ARPEGGIO, "width", TimbreScale.SHARE, 0.4f, 0f, 1f),

    DRUM_LEVEL(TimbrePart.DRUMS, "level", TimbreScale.SHARE, 0.5f, 0f, 1f, true),
    DRUM_KICK(TimbrePart.DRUMS, "kick", TimbreScale.SHARE, 1f, 0f, 1f, true),
    DRUM_SNARE(TimbrePart.DRUMS, "snare", TimbreScale.SHARE, 0.7f, 0f, 1f, true),
    DRUM_HAT(TimbrePart.DRUMS, "hat", TimbreScale.SHARE, 0.4f, 0f, 1f, true),
    DRUM_CLAP(TimbrePart.DRUMS, "clap", TimbreScale.SHARE, 0.6f, 0f, 1f, true),
    DRUM_OPEN_HAT(TimbrePart.DRUMS, "open_hat", TimbreScale.SHARE, 0.4f, 0f, 1f, true),
    DRUM_COWBELL(TimbrePart.DRUMS, "cowbell", TimbreScale.SHARE, 0.4f, 0f, 1f, true),
    DRUM_RAIN(TimbrePart.DRUMS, "rain", TimbreScale.SHARE, 0f, 0f, 1f, true),
    DRUM_REVERB(TimbrePart.DRUMS, "reverb", TimbreScale.SHARE, 0.1f, 0f, 1f, true),
    DRUM_CUTOFF(TimbrePart.DRUMS, "cutoff", TimbreScale.HERTZ, 12_000f, 200f, 18_000f),
    DRUM_KICK_DECAY(TimbrePart.DRUMS, "kick_decay", TimbreScale.SECONDS, 0.22f, 0.03f, 1f),
    DRUM_SNARE_DECAY(TimbrePart.DRUMS, "snare_decay", TimbreScale.SECONDS, 0.14f, 0.02f, 1f),
    DRUM_HAT_DECAY(TimbrePart.DRUMS, "hat_decay", TimbreScale.SECONDS, 0.035f, 0.005f, 0.5f),
    DRUM_CLAP_DECAY(TimbrePart.DRUMS, "clap_decay", TimbreScale.SECONDS, 0.12f, 0.02f, 1f),
    DRUM_OPEN_HAT_DECAY(TimbrePart.DRUMS, "open_hat_decay", TimbreScale.SECONDS, 0.25f, 0.03f, 1.5f),
    DRUM_COWBELL_DECAY(TimbrePart.DRUMS, "cowbell_decay", TimbreScale.SECONDS, 0.12f, 0.02f, 1f),
    DRUM_KICK_TONE(TimbrePart.DRUMS, "kick_tone", TimbreScale.HERTZ, 50f, 30f, 120f),
    DRUM_KICK_SWEEP(TimbrePart.DRUMS, "kick_sweep", TimbreScale.HERTZ_WIDTH, 260f, 0f, 600f),
    DRUM_COWBELL_TONE(TimbrePart.DRUMS, "cowbell_tone", TimbreScale.HERTZ, 800f, 500f, 1200f),
    DRUM_SNARE_RING(TimbrePart.DRUMS, "snare_ring", TimbreScale.SHARE, 0f, 0f, 1f),
    DRUM_HAT_METAL(TimbrePart.DRUMS, "hat_metal", TimbreScale.SHARE, 0f, 0f, 1f),
    DRUM_DELAY(TimbrePart.DRUMS, "delay", TimbreScale.SHARE, 0f, 0f, 1f),

    BASS_LEVEL(TimbrePart.BASS, "level", TimbreScale.SHARE, 0.5f, 0f, 1f, true),
    BASS_CUTOFF(TimbrePart.BASS, "cutoff", TimbreScale.HERTZ, 400f, 40f, 12_000f, true),
    BASS_DECAY(TimbrePart.BASS, "decay", TimbreScale.SECONDS, 0.5f, 0.03f, 8f, true),
    BASS_SUB(TimbrePart.BASS, "sub", TimbreScale.SHARE, 0.5f, 0f, 1f, true),
    BASS_DRIVE(TimbrePart.BASS, "drive", TimbreScale.SHARE, 0f, 0f, 1f, true),
    BASS_WOBBLE(TimbrePart.BASS, "wobble", TimbreScale.SHARE, 0f, 0f, 1f, true),
    BASS_VOWEL(TimbrePart.BASS, "vowel", TimbreScale.SHARE, 0f, 0f, 1f, true),
    BASS_GROWL(TimbrePart.BASS, "growl", TimbreScale.SHARE, 0f, 0f, 1f, true),
    BASS_WOBBLE_STEPS(TimbrePart.BASS, "wobble_steps", TimbreScale.STEPS, 4f, 1f, 16f),
    BASS_ATTACK(TimbrePart.BASS, "attack", TimbreScale.SECONDS, 0.004f, 0.002f, 0.5f),
    BASS_SUSTAIN(TimbrePart.BASS, "sustain", TimbreScale.SHARE, 0.6f, 0f, 1f),
    BASS_RELEASE(TimbrePart.BASS, "release", TimbreScale.SECONDS, 0.06f, 0.01f, 2f),
    BASS_GLIDE(TimbrePart.BASS, "glide", TimbreScale.SECONDS, 0.08f, 0.005f, 1f),
    BASS_SWEEP(TimbrePart.BASS, "sweep", TimbreScale.HERTZ_WIDTH, 600f, 0f, 12_000f),
    BASS_DAMPING(TimbrePart.BASS, "damping", TimbreScale.RESONANCE, 1.2f, 0.3f, 2f),
    BASS_REGISTER(TimbrePart.BASS, "register", TimbreScale.NOTE, 28f, 24f, 48f),
    BASS_DETUNE(TimbrePart.BASS, "detune", TimbreScale.CENTS, 0.1f, 0f, 1f),
    BASS_SOFT(TimbrePart.BASS, "soft", TimbreScale.SHARE, 0f, 0f, 1f),
    BASS_DELAY(TimbrePart.BASS, "delay", TimbreScale.SHARE, 0f, 0f, 1f),
    BASS_REVERB(TimbrePart.BASS, "reverb", TimbreScale.SHARE, 0f, 0f, 1f),

    SAMPLE_1_LEVEL(TimbrePart.SAMPLE_1, "level", TimbreScale.SHARE, 0.6f, 0f, 1f, true),
    SAMPLE_1_PITCH(TimbrePart.SAMPLE_1, "pitch", TimbreScale.SEMITONES, 0f, -24f, 24f, true),
    SAMPLE_1_ROOT(TimbrePart.SAMPLE_1, "root", TimbreScale.NOTE, 60f, 24f, 96f, true),
    SAMPLE_1_CUTOFF(TimbrePart.SAMPLE_1, "cutoff", TimbreScale.HERTZ, 18_000f, 200f, 18_000f, true),
    SAMPLE_1_DECAY(TimbrePart.SAMPLE_1, "decay", TimbreScale.SECONDS, 8f, 0.02f, 8f, true),
    SAMPLE_1_REVERB(TimbrePart.SAMPLE_1, "reverb", TimbreScale.SHARE, 0.15f, 0f, 1f, true),
    SAMPLE_1_DELAY(TimbrePart.SAMPLE_1, "delay", TimbreScale.SHARE, 0f, 0f, 1f, true),
    SAMPLE_1_START(TimbrePart.SAMPLE_1, "start", TimbreScale.SHARE, 0f, 0f, 1f),
    SAMPLE_1_END(TimbrePart.SAMPLE_1, "end", TimbreScale.SHARE, 1f, 0f, 1f),
    SAMPLE_1_REVERSE(TimbrePart.SAMPLE_1, "reverse", TimbreScale.SHARE, 0f, 0f, 1f),

    SAMPLE_2_LEVEL(TimbrePart.SAMPLE_2, "level", TimbreScale.SHARE, 0.6f, 0f, 1f, true),
    SAMPLE_2_PITCH(TimbrePart.SAMPLE_2, "pitch", TimbreScale.SEMITONES, 0f, -24f, 24f, true),
    SAMPLE_2_ROOT(TimbrePart.SAMPLE_2, "root", TimbreScale.NOTE, 60f, 24f, 96f, true),
    SAMPLE_2_CUTOFF(TimbrePart.SAMPLE_2, "cutoff", TimbreScale.HERTZ, 18_000f, 200f, 18_000f, true),
    SAMPLE_2_DECAY(TimbrePart.SAMPLE_2, "decay", TimbreScale.SECONDS, 8f, 0.02f, 8f, true),
    SAMPLE_2_REVERB(TimbrePart.SAMPLE_2, "reverb", TimbreScale.SHARE, 0.15f, 0f, 1f, true),
    SAMPLE_2_DELAY(TimbrePart.SAMPLE_2, "delay", TimbreScale.SHARE, 0f, 0f, 1f, true),
    SAMPLE_2_START(TimbrePart.SAMPLE_2, "start", TimbreScale.SHARE, 0f, 0f, 1f),
    SAMPLE_2_END(TimbrePart.SAMPLE_2, "end", TimbreScale.SHARE, 1f, 0f, 1f),
    SAMPLE_2_REVERSE(TimbrePart.SAMPLE_2, "reverse", TimbreScale.SHARE, 0f, 0f, 1f),

    DELAY_STEPS(TimbrePart.EFFECTS, "delay_steps", TimbreScale.STEPS, 3f, 1f, 8f, true),
    DELAY_FEEDBACK(TimbrePart.EFFECTS, "delay_feedback", TimbreScale.SHARE, 0.4f, 0f, 0.85f, true),
    REVERB_LEVEL(TimbrePart.EFFECTS, "reverb_level", TimbreScale.SHARE, 0.6f, 0f, 1f, true),
    REVERB_SECONDS(TimbrePart.EFFECTS, "reverb_seconds", TimbreScale.SECONDS, 2.5f, 0.3f, 12f, true),
    VOCODER(TimbrePart.EFFECTS, "vocoder", TimbreScale.SHARE, 0f, 0f, 1f, true),
    DRIVE(TimbrePart.EFFECTS, "drive", TimbreScale.SHARE, 0f, 0f, 1f, true),
    CRUSH(TimbrePart.EFFECTS, "crush", TimbreScale.SHARE, 0f, 0f, 1f, true),
    CHORUS(TimbrePart.EFFECTS, "chorus", TimbreScale.SHARE, 0f, 0f, 1f, true),
    PHASER(TimbrePart.EFFECTS, "phaser", TimbreScale.SHARE, 0f, 0f, 1f, true),
    PHASER_STEPS(TimbrePart.EFFECTS, "phaser_steps", TimbreScale.STEPS, 16f, 1f, 32f, true),
    GATE(TimbrePart.EFFECTS, "gate", TimbreScale.SHARE, 0f, 0f, 1f, true),
    GATE_STEPS(TimbrePart.EFFECTS, "gate_steps", TimbreScale.STEPS, 2f, 1f, 8f, true),
    DELAY_CUTOFF(TimbrePart.EFFECTS, "delay_cutoff", TimbreScale.HERTZ, 3500f, 300f, 16_000f),
    REVERB_CUTOFF(TimbrePart.EFFECTS, "reverb_cutoff", TimbreScale.HERTZ, 5000f, 500f, 16_000f),
    ;

    /** スライダーの位置(0〜1)から値を求める。JSON が読みやすいように、桁を落とす。 */
    fun valueAt(position: Float): Float {
        val p = position.coerceIn(0f, 1f)
        val value = when (scale) {
            TimbreScale.SECONDS, TimbreScale.HERTZ -> min * (max / min).pow(p)
            TimbreScale.HERTZ_WIDTH -> max * p * p * p
            TimbreScale.RESONANCE -> max + (min - max) * p
            else -> min + (max - min) * p
        }
        return BigDecimal(value.toDouble()).round(MathContext(DIGITS)).toFloat().coerceIn(min, max)
    }

    fun positionOf(value: Float): Float = when (scale) {
        TimbreScale.SECONDS, TimbreScale.HERTZ -> ln(value / min) / ln(max / min)
        TimbreScale.HERTZ_WIDTH -> cbrt(value / max)
        TimbreScale.RESONANCE -> (max - value) / (max - min)
        else -> (value - min) / (max - min)
    }.coerceIn(0f, 1f)

    companion object {
        private const val DIGITS = 3

        /** サンプルの項目のうち、[slot] 番目の [id]。 */
        fun ofSample(slot: Int, id: String) = entries.first { it.part.slot == slot && it.id == id }
    }
}

/** パッチの `sound` のうち、音色とエフェクト。値の検査は Rust 側が行う。 */
data class Timbre(private val values: Map<TimbreItem, Float>) {
    operator fun get(item: TimbreItem): Float = values.getValue(item)

    companion object {
        /** 省いてある項目は初期値に、範囲の外の値は端にする。Rust 側と同じ読み方。 */
        fun from(sound: String): Timbre {
            val json = JSONObject(sound)
            val parts = TimbrePart.entries.associateWith { it.find(json) }
            return Timbre(
                TimbreItem.entries.associateWith {
                    val value = parts[it.part]?.optDouble(it.id, it.default.toDouble())?.toFloat() ?: it.default
                    value.coerceIn(it.min, it.max)
                },
            )
        }

        /** [sound] のうち、[item] だけを書き換える。 */
        fun edit(sound: String, item: TimbreItem, value: Float): String {
            val json = JSONObject(sound)
            val part = item.part.find(json) ?: JSONObject().also { item.part.put(json, it) }
            // Float のまま Double にすると、0.55 が 0.550000011920929 になる。
            part.put(item.id, value.toString().toDouble())
            return json.toString()
        }

        private fun TimbrePart.find(json: JSONObject): JSONObject? = if (slot == null) {
            json.optJSONObject(id)
        } else {
            json.optJSONArray(id)?.optJSONObject(slot)?.optJSONObject("sound")
        }

        private fun TimbrePart.put(json: JSONObject, settings: JSONObject) {
            if (slot == null) json.put(id, settings) else json.sampleSlot(slot).put("sound", settings)
        }
    }
}

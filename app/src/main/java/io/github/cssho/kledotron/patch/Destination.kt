package io.github.cssho.kledotron.patch

import androidx.annotation.StringRes
import io.github.cssho.kledotron.R

/** 送り先のまとまり。つなぐ画面の切り替えに使う。 */
enum class Section(@param:StringRes val label: Int) {
    PAD(R.string.section_pad),
    ARPEGGIO(R.string.section_arpeggio),
    DRUMS(R.string.section_drums),
    BASS(R.string.section_bass),
    SAMPLES(R.string.section_samples),
    GLOBAL(R.string.section_global),
}

/** 変調の送り先。並びは Rust 側の `Destination` の値と一致させる。[id] は保存に使うので変えない。 */
enum class Destination(val id: String, val section: Section, @param:StringRes val label: Int) {
    PAD_PITCH("pad_pitch", Section.PAD, R.string.destination_pitch),
    PAD_VOLUME("pad_volume", Section.PAD, R.string.destination_volume),
    PAD_BRIGHTNESS("pad_brightness", Section.PAD, R.string.destination_brightness),
    PAD_DENSITY("pad_density", Section.PAD, R.string.destination_density),
    PAD_SEND("pad_send", Section.PAD, R.string.destination_send),
    ARP_PITCH("arp_pitch", Section.ARPEGGIO, R.string.destination_pitch),
    ARP_VOLUME("arp_volume", Section.ARPEGGIO, R.string.destination_volume),
    ARP_BRIGHTNESS("arp_brightness", Section.ARPEGGIO, R.string.destination_brightness),
    ARP_DENSITY("arp_density", Section.ARPEGGIO, R.string.destination_density),
    ARP_SEND("arp_send", Section.ARPEGGIO, R.string.destination_send),
    DRUM_VOLUME("drum_volume", Section.DRUMS, R.string.destination_volume),
    DRUM_BRIGHTNESS("drum_brightness", Section.DRUMS, R.string.destination_brightness),
    DRUM_DENSITY("drum_density", Section.DRUMS, R.string.destination_density),
    DRUM_SEND("drum_send", Section.DRUMS, R.string.destination_send),
    TEMPO("tempo", Section.GLOBAL, R.string.destination_tempo),
    REVERB_DEPTH("reverb_depth", Section.GLOBAL, R.string.destination_reverb_depth),
    BASS_VOLUME("bass_volume", Section.BASS, R.string.destination_volume),
    BASS_BRIGHTNESS("bass_brightness", Section.BASS, R.string.destination_brightness),
    BASS_DENSITY("bass_density", Section.BASS, R.string.destination_density),
    BASS_WOBBLE("bass_wobble", Section.BASS, R.string.destination_wobble),
    BASS_SEND("bass_send", Section.BASS, R.string.destination_send),
    SAMPLE_VOLUME("sample_volume", Section.SAMPLES, R.string.destination_volume),
    SAMPLE_BRIGHTNESS("sample_brightness", Section.SAMPLES, R.string.destination_brightness),
    SAMPLE_DENSITY("sample_density", Section.SAMPLES, R.string.destination_density),
    DRIVE("drive", Section.GLOBAL, R.string.timbre_drive),
    CRUSH("crush", Section.GLOBAL, R.string.timbre_crush),
    CHORUS("chorus", Section.GLOBAL, R.string.timbre_chorus),
    PHASER("phaser", Section.GLOBAL, R.string.destination_phaser),
    GATE("gate", Section.GLOBAL, R.string.destination_gate),
    DELAY_FEEDBACK("delay_feedback", Section.GLOBAL, R.string.timbre_delay_feedback),
    ;

    /** 曲全体にかけるエフェクトを動かすか。 */
    val movesEffect get() = section == Section.GLOBAL && this != TEMPO && this != REVERB_DEPTH
}

use crate::{Clock, Destination, ModMatrix, Phrase, Quantizer, Scale, Voice};

const BASE_BPM: f32 = 100.0;
const TEMPO_DOWN_BPM: f32 = 40.0;
const TEMPO_UP_BPM: f32 = 60.0;
const ROOT_A3: i32 = 57;
const OUTPUT_GAIN: f32 = 0.45;

const PITCH_RANGE_DEGREES: f32 = 7.0;
const VOLUME_BOOST: f32 = 0.6;
const BRIGHTNESS_RANGE_OCTAVES: f32 = 2.5;
/// 密度を最小にしても、音が完全にはなくならないようにする。
const MAX_DROP_PROBABILITY: f32 = 0.9;

/// ソースの値は 50 Hz で届くので、その段差が聞こえない程度にならす。
const CONTROL_SMOOTHING_SECONDS: f32 = 0.03;
const TEMPO_SMOOTHING_SECONDS: f32 = 0.4;

/// 最初の音の立ち上がりを鈍らせないように、鳴り始めは短くする。
const FADE_IN_SECONDS: f32 = 0.01;
/// 音がぶつ切りに聞こえないように、停止は余韻を残して消す。
const FADE_OUT_SECONDS: f32 = 0.3;

/// クロック、フレーズ、クオンタイザ、ボイスをつないで音を作る。
///
/// `render` は音声コールバックから呼ばれる。メモリ確保、ロック、入出力をしない。
pub struct Engine {
    clock: Clock,
    phrase: Phrase,
    quantizer: Quantizer,
    voice: Voice,
    random: Random,
    last_degree: i32,
    volume: Smoothed,
    brightness: Smoothed,
    tempo: Smoothed,
    playing: bool,
    fade: f32,
    fade_in_step: f32,
    fade_out_step: f32,
}

impl Engine {
    /// 停止した状態で作る。
    pub fn new(sample_rate: f32) -> Self {
        Self {
            clock: Clock::new(sample_rate, BASE_BPM),
            phrase: Phrase::DEFAULT,
            quantizer: Quantizer::new(ROOT_A3, Scale::MINOR_PENTATONIC),
            voice: Voice::new(sample_rate),
            random: Random::new(),
            last_degree: 0,
            volume: Smoothed::new(sample_rate, CONTROL_SMOOTHING_SECONDS),
            brightness: Smoothed::new(sample_rate, CONTROL_SMOOTHING_SECONDS),
            tempo: Smoothed::new(sample_rate, TEMPO_SMOOTHING_SECONDS),
            playing: false,
            fade: 0.0,
            fade_in_step: 1.0 / (FADE_IN_SECONDS * sample_rate),
            fade_out_step: 1.0 / (FADE_OUT_SECONDS * sample_rate),
        }
    }

    pub fn set_playing(&mut self, playing: bool) {
        self.playing = playing;
    }

    /// 停止のフェードが終わり、無音だけを出しているか。
    pub fn is_silent(&self) -> bool {
        !self.playing && self.fade == 0.0
    }

    /// インターリーブ形式のバッファを埋める。全チャンネルに同じ音を出す。
    pub fn render(&mut self, output: &mut [f32], channels: usize, matrix: &ModMatrix) {
        let targets = Targets::read(matrix);
        if self.fade == 0.0 {
            // 鳴り始めは、前の値から滑らせずに今の値で始める。
            self.volume.jump_to(targets.volume);
            self.brightness.jump_to(targets.brightness);
            self.tempo.jump_to(targets.tempo);
            self.clock.set_bpm(bpm(targets.tempo));
        }
        for frame in output.chunks_mut(channels) {
            frame.fill(self.next_sample(&targets));
        }
    }

    fn next_sample(&mut self, targets: &Targets) -> f32 {
        if self.playing {
            self.fade = (self.fade + self.fade_in_step).min(1.0);
        } else {
            self.fade = (self.fade - self.fade_out_step).max(0.0);
            if self.fade == 0.0 {
                return 0.0;
            }
        }
        let volume = self.volume.advance(targets.volume);
        let brightness = self.brightness.advance(targets.brightness);
        if self.tempo.current != targets.tempo {
            let tempo = self.tempo.advance(targets.tempo);
            self.clock.set_bpm(bpm(tempo));
        }

        if let Some(step) = self.clock.tick() {
            // 消えていく途中で次の音が鳴ると、切れ方が不自然になる。
            if self.playing {
                self.play_step(step, targets);
            }
        }
        // 両端の傾きが 0 の曲線で、消え際の角をなくす。
        let fade = self.fade * self.fade * (3.0 - 2.0 * self.fade);
        let sample = self
            .voice
            .next_sample(brightness * BRIGHTNESS_RANGE_OCTAVES);
        (sample * OUTPUT_GAIN * volume_gain(volume) * fade).clamp(-1.0, 1.0)
    }

    fn play_step(&mut self, step: u64, targets: &Targets) {
        let chance = self.random.next();
        let written = self.phrase.degree_at(step);
        let plays = match written {
            Some(_) => chance >= -targets.density * MAX_DROP_PROBABILITY,
            None => chance < targets.density,
        };
        // 休符を埋める時は、直前の音をくり返す。
        self.last_degree = written.unwrap_or(self.last_degree);
        if plays {
            let shift = (targets.pitch * PITCH_RANGE_DEGREES).round() as i32;
            self.voice
                .note_on(self.quantizer.frequency(self.last_degree + shift));
        }
    }
}

/// 各送り先に届いている変調(-1〜+1)。0 で元の音。
struct Targets {
    pitch: f32,
    volume: f32,
    brightness: f32,
    density: f32,
    tempo: f32,
}

impl Targets {
    fn read(matrix: &ModMatrix) -> Self {
        Self {
            pitch: matrix.modulation(Destination::Pitch),
            volume: matrix.modulation(Destination::Volume),
            brightness: matrix.modulation(Destination::Brightness),
            density: matrix.modulation(Destination::Density),
            tempo: matrix.modulation(Destination::Tempo),
        }
    }
}

fn volume_gain(modulation: f32) -> f32 {
    1.0 + modulation * if modulation < 0.0 { 1.0 } else { VOLUME_BOOST }
}

fn bpm(modulation: f32) -> f32 {
    let range = if modulation < 0.0 {
        TEMPO_DOWN_BPM
    } else {
        TEMPO_UP_BPM
    };
    BASE_BPM + modulation * range
}

/// 目標値に滑らかに近づく値。
struct Smoothed {
    current: f32,
    rate: f32,
}

impl Smoothed {
    /// これより近づいたら目標値に一致させる。
    const SNAP: f32 = 1.0e-5;

    fn new(sample_rate: f32, seconds: f32) -> Self {
        Self {
            current: 0.0,
            rate: 1.0 - (-1.0 / (seconds * sample_rate)).exp(),
        }
    }

    fn jump_to(&mut self, target: f32) {
        self.current = target;
    }

    fn advance(&mut self, target: f32) -> f32 {
        let distance = target - self.current;
        if distance.abs() < Self::SNAP {
            self.current = target;
        } else {
            self.current += distance * self.rate;
        }
        self.current
    }
}

/// 確保のいらない簡単な擬似乱数(xorshift)。
struct Random(u32);

impl Random {
    fn new() -> Self {
        Self(0x9E37_79B9)
    }

    /// 0 以上 1 未満。
    fn next(&mut self) -> f32 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 17;
        self.0 ^= self.0 << 5;
        (self.0 >> 8) as f32 / (1 << 24) as f32
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f32 = 48_000.0;

    /// 1 つの送り先だけを動かして鳴らし、発音したステップと周波数を集める。
    fn notes(destination: Destination, modulation: f32, steps: u64) -> Vec<(u64, f32)> {
        let matrix = ModMatrix::new();
        matrix.set_contribution(0, 1.0);
        matrix.set_amount(0, destination, modulation);
        let targets = Targets::read(&matrix);
        let mut engine = Engine::new(RATE);
        (0..steps)
            .filter_map(|step| {
                engine.voice = Voice::new(RATE);
                engine.play_step(step, &targets);
                engine.voice.frequency().map(|f| (step, f))
            })
            .collect()
    }

    #[test]
    fn shifted_pitches_stay_in_the_scale() {
        for i in -20..=20 {
            for (_, hz) in notes(Destination::Pitch, i as f32 / 20.0, 32) {
                let note = 69.0 + 12.0 * (hz / 440.0).log2();
                assert!((note - note.round()).abs() < 0.01, "{hz} Hz");
                let semitone = (note.round() as i32 - ROOT_A3).rem_euclid(12);
                assert!([0, 3, 5, 7, 10].contains(&semitone), "{hz} Hz");
            }
        }
    }

    #[test]
    fn density_thins_out_and_fills_in() {
        let count = |m| notes(Destination::Density, m, 3200).len();
        let written = count(0.0);
        assert!(count(-1.0) > 0 && count(-1.0) < written / 5);
        assert!((written * 2 / 5..written * 7 / 10).contains(&count(-0.5)));
        assert!(count(0.5) > written && count(0.5) < 3200);
        assert_eq!(count(1.0), 3200);
    }

    #[test]
    fn ranges_match_the_specification() {
        assert_eq!((bpm(-1.0), bpm(0.0), bpm(1.0)), (60.0, 100.0, 160.0));
        assert_eq!((volume_gain(-1.0), volume_gain(0.0)), (0.0, 1.0));
        assert!((volume_gain(1.0) - 1.6).abs() < 1e-6);
    }
}

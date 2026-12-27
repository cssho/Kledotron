//! マイクの音から、大きさと明るさを読む。

/// 息や風の低い音を除く高さ(Hz)。
const LOW_CUT: f32 = 80.0;
const ATTACK_SECONDS: f32 = 0.008;
const RELEASE_SECONDS: f32 = 0.12;
const TONE_SECONDS: f32 = 0.04;
const FLOOR_DB: f32 = -90.0;
/// これより小さい音は、部屋や機器の雑音とみなし、明るさを読まない。
const QUIET_DB: f32 = -60.0;

/// 入力コールバックの中で使う。メモリ確保、ロック、入出力をしない。
pub struct Listener {
    sample_rate: f32,
    low_cut: f32,
    attack: f32,
    release: f32,
    tone_rate: f32,
    low: f32,
    previous: f32,
    loudness: f32,
    power: f32,
    change: f32,
    tone: f32,
}

impl Listener {
    pub fn new(sample_rate: f32) -> Self {
        let rate = |seconds: f32| 1.0 - (-1.0 / (seconds * sample_rate)).exp();
        Self {
            sample_rate,
            low_cut: 1.0 - (-std::f32::consts::TAU * LOW_CUT / sample_rate).exp(),
            attack: rate(ATTACK_SECONDS),
            release: rate(RELEASE_SECONDS),
            tone_rate: rate(TONE_SECONDS),
            low: 0.0,
            previous: 0.0,
            loudness: 0.0,
            power: 0.0,
            change: 0.0,
            tone: f32::NAN,
        }
    }

    /// 1 チャンネルの音を読む。数でない値は、無音として扱う。
    pub fn hear(&mut self, samples: &[f32]) {
        for sample in samples {
            let sample = if sample.is_finite() { *sample } else { 0.0 };
            self.low += (sample - self.low) * self.low_cut;
            let sound = sample - self.low;
            let step = sound - self.previous;
            self.previous = sound;

            let power = sound * sound;
            let rate = if power > self.loudness {
                self.attack
            } else {
                self.release
            };
            self.loudness += (power - self.loudness) * rate;
            self.power += (power - self.power) * self.tone_rate;
            self.change += (step * step - self.change) * self.tone_rate;
        }
        if self.level() > QUIET_DB && self.power > 0.0 {
            // 隣どうしの差の大きさは、音の高さに比例する。
            let ratio = (self.change / self.power).sqrt() * 0.5;
            let hz = ratio.min(1.0).asin() * self.sample_rate / std::f32::consts::PI;
            self.tone = hz.max(LOW_CUT).log2();
        }
    }

    /// 音の大きさ(dB)。いちばん大きい音で、およそ 0。
    pub fn level(&self) -> f32 {
        (10.0 * (self.loudness + 1e-12).log10()).max(FLOOR_DB)
    }

    /// 音の明るさ(Hz の対数、底は 2)。静かな間は最後の値を保つ。まだ音を聞いていなければ NaN。
    pub fn tone(&self) -> f32 {
        self.tone
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f32 = 48_000.0;

    fn sine(hz: f32, level: f32, seconds: f32) -> Vec<f32> {
        (0..(seconds * RATE) as usize)
            .map(|i| (std::f32::consts::TAU * hz * i as f32 / RATE).sin() * level)
            .collect()
    }

    #[test]
    fn tone_follows_the_pitch_of_a_whistle() {
        for hz in [300.0, 1000.0, 4000.0] {
            let mut listener = Listener::new(RATE);
            listener.hear(&sine(hz, 0.1, 0.5));
            assert!((listener.tone().exp2() / hz - 1.0).abs() < 0.05, "{hz}");
        }
    }

    #[test]
    fn a_clap_is_seen_at_once_and_fades() {
        let mut listener = Listener::new(RATE);
        listener.hear(&vec![0.0; 4800]);
        assert_eq!(listener.level(), FLOOR_DB);
        listener.hear(&sine(1500.0, 0.5, 0.02));
        assert!(listener.level() > -12.0);
        listener.hear(&vec![0.0; 9600]);
        assert!(listener.level() < -15.0);
        listener.hear(&vec![0.0; 96_000]);
        assert!(listener.level() < -80.0);
    }

    #[test]
    fn quiet_rooms_and_broken_input_do_not_move_the_tone() {
        let mut listener = Listener::new(RATE);
        listener.hear(&sine(3000.0, 0.0002, 0.5));
        assert!(listener.tone().is_nan());
        listener.hear(&sine(500.0, 0.1, 0.5));
        let tone = listener.tone();
        listener.hear(&vec![0.0; 96_000]);
        listener.hear(&sine(3000.0, 0.0002, 0.5));
        assert!((listener.tone() - tone).abs() < 1.0);
        listener.hear(&[f32::NAN, f32::INFINITY]);
        assert!(listener.level().is_finite() && listener.tone().is_finite());
    }
}

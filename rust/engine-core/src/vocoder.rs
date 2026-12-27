//! 声の響きを、今のコードの和音に移す。

use crate::dsp::{flush, Filter, Oscillator, Random, CONTROL_FRAMES};
use crate::harmony::{Chord, MAX_PAD_VOICES};
use crate::quantizer::midi_to_hz;

const BANDS: usize = 16;
const LOWEST_HZ: f32 = 140.0;
const HIGHEST_HZ: f32 = 7500.0;
const DAMPING: f32 = 0.28;
/// 和音を置く高さ。声の通り道の響きが分かるように、低めから積む。
const REGISTER: i32 = 50;
const VOICES: usize = 5;
/// これより高い帯では、サ行などが聞こえるように雑音を混ぜる。
const BREATH_HZ: f32 = 3000.0;
const BREATH: f32 = 0.5;
const ATTACK_SECONDS: f32 = 0.003;
const RELEASE_SECONDS: f32 = 0.03;
/// 同じ強さで続く音は、この長さで慣れて聞こえなくなる。スピーカーから回り込んだ音が居座らない。
const HABIT_SECONDS: f32 = 1.5;
const HABIT: f32 = 0.85;
/// 声の大きさをそろえる速さと、小さい声を持ち上げる上限。
const LEVEL_SECONDS: f32 = 0.8;
const QUIETEST_VOICE: f32 = 0.012;
const GAIN: f32 = 2.2;

struct Band {
    voice: Filter,
    tone: Filter,
    /// 声の、この帯の強さ。
    now: f32,
    usual: f32,
    breath: f32,
}

pub struct Vocoder {
    sample_rate: f32,
    bands: [Band; BANDS],
    oscillators: [Oscillator; MAX_PAD_VOICES],
    voices: usize,
    noise: Random,
    attack: f32,
    release: f32,
    habit: f32,
    level_rate: f32,
    level: f32,
    amount: f32,
    amount_step: f32,
}

impl Vocoder {
    pub fn new(sample_rate: f32) -> Self {
        let rate = |seconds: f32| 1.0 - (-1.0 / (seconds * sample_rate)).exp();
        Self {
            sample_rate,
            bands: std::array::from_fn(|i| {
                let place = i as f32 / (BANDS - 1) as f32;
                let hz = LOWEST_HZ * (HIGHEST_HZ / LOWEST_HZ).powf(place);
                let filter = || {
                    let mut filter = Filter::default();
                    filter.set_cutoff(hz, sample_rate);
                    filter
                };
                Band {
                    voice: filter(),
                    tone: filter(),
                    now: 0.0,
                    usual: 0.0,
                    breath: if hz > BREATH_HZ { BREATH } else { 0.0 },
                }
            }),
            oscillators: std::array::from_fn(|i| Oscillator::with_phase(i as f32 * 0.37 % 1.0)),
            voices: 0,
            noise: Random::new(0x2545_F491),
            attack: rate(ATTACK_SECONDS),
            release: rate(RELEASE_SECONDS),
            habit: rate(HABIT_SECONDS),
            level_rate: rate(LEVEL_SECONDS),
            level: 0.0,
            amount: 0.0,
            amount_step: 0.0,
        }
    }

    /// 歌う和音を決める。
    pub fn sing(&mut self, chord: &Chord) {
        let (notes, count) = chord.voicing(REGISTER, VOICES);
        self.voices = count;
        for (oscillator, note) in self.oscillators.iter_mut().zip(&notes[..count]) {
            oscillator.set_frequency(midi_to_hz(*note), self.sample_rate);
        }
    }

    /// 次の [`CONTROL_FRAMES`] の間に、この大きさへ移る。
    pub fn control(&mut self, amount: f32) {
        self.amount_step = (amount - self.amount) / CONTROL_FRAMES as f32;
    }

    pub fn is_silent(&self) -> bool {
        self.amount <= 0.0 && self.amount_step <= 0.0
    }

    pub fn next_sample(&mut self, voice: f32) -> f32 {
        self.amount = (self.amount + self.amount_step).clamp(0.0, 1.0);
        let mut tone = 0.0;
        for oscillator in &mut self.oscillators[..self.voices] {
            tone += oscillator.next(0.0);
        }
        tone /= (self.voices.max(1) as f32).sqrt();
        let noise = self.noise.next() * 2.0 - 1.0;

        let (mut sung, mut loudness) = (0.0, 0.0);
        for band in &mut self.bands {
            let heard = (band.voice.process(voice, DAMPING).band * DAMPING).abs();
            let rate = if heard > band.now {
                self.attack
            } else {
                self.release
            };
            band.now = flush(band.now + (heard - band.now) * rate);
            band.usual = flush(band.usual + (band.now - band.usual) * self.habit);
            let fresh = (band.now - band.usual * HABIT).max(0.0);
            loudness += fresh;
            let source = tone + noise * band.breath;
            sung += band.tone.process(source, DAMPING).band * DAMPING * fresh;
        }
        // 大きくなった声にはすぐに合わせ、小さくなった時はゆっくり戻す。
        if loudness > self.level {
            self.level += (loudness - self.level) * self.attack;
        } else {
            self.level += (loudness - self.level) * self.level_rate;
        }
        let sung = sung / self.level.max(QUIETEST_VOICE) * GAIN;
        // どんな入力でも、出る大きさには上限がある。
        sung / (1.0 + sung.abs()) * self.amount
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::harmony::Key;

    const RATE: usize = 48_000;

    fn vocoder() -> Vocoder {
        let mut vocoder = Vocoder::new(RATE as f32);
        vocoder.sing(&Key::new(9, 5, 0).chord(0, 3));
        vocoder.control(1.0);
        for _ in 0..CONTROL_FRAMES {
            vocoder.next_sample(0.0);
        }
        vocoder.control(1.0);
        vocoder
    }

    fn rms(samples: &[f32]) -> f32 {
        (samples.iter().map(|s| s * s).sum::<f32>() / samples.len() as f32).sqrt()
    }

    /// 1 秒に 4 回区切る、声に似た音。
    fn syllable(i: usize, hz: f32) -> f32 {
        let t = i as f32 / RATE as f32;
        let pulse = 2.0 * (t * hz % 1.0) - 1.0;
        let gate = (t * 4.0 % 1.0 < 0.6) as u8 as f32;
        pulse * gate * 0.1
    }

    #[test]
    fn speech_sings_and_silence_stays_silent() {
        let mut vocoder = vocoder();
        let silent: Vec<f32> = (0..RATE).map(|_| vocoder.next_sample(0.0)).collect();
        assert!(rms(&silent) < 1e-4);
        let sung: Vec<f32> = (0..RATE * 2)
            .map(|i| vocoder.next_sample(syllable(i, 130.0)))
            .collect();
        assert!(rms(&sung[RATE..]) > 0.05, "{}", rms(&sung[RATE..]));
        assert!(sung.iter().all(|s| s.is_finite() && s.abs() < 1.0));
    }

    #[test]
    fn a_steady_noise_is_forgotten() {
        let mut vocoder = vocoder();
        let hum =
            |i: usize| (i as f32 * 1000.0 / RATE as f32 * std::f32::consts::TAU).sin() * 0.002;
        let sung: Vec<f32> = (0..RATE * 8).map(|i| vocoder.next_sample(hum(i))).collect();
        assert!(rms(&sung[RATE * 7..]) < rms(&sung[..RATE / 4]) * 0.4);
    }

    #[test]
    fn a_speaker_next_to_the_microphone_does_not_howl_forever() {
        // 出た音が 20 ms 後に、マイクへ戻る。
        for back in [0.1, 0.5, 1.0, 2.5] {
            let mut vocoder = vocoder();
            let mut out = vec![0.0_f32; RATE * 12];
            for i in 0..out.len() {
                let returned = if i >= 960 { out[i - 960] * back } else { 0.0 };
                let voice = if i < RATE { syllable(i, 180.0) } else { 0.0 };
                out[i] = vocoder.next_sample(voice + returned);
            }
            let (singing, left) = (rms(&out[..RATE]), rms(&out[RATE * 10..]));
            println!("{back}: {singing} -> {left}");
            assert!(left < singing * 0.7, "{back}: {singing} -> {left}");
        }
    }
}

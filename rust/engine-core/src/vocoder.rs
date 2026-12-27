//! 声の響きを、今のコードの和音に移す。

use crate::dsp::{flush, Filter, Oscillator, Random, CONTROL_FRAMES};
use crate::harmony::{Chord, MAX_PAD_VOICES};
use crate::quantizer::midi_to_hz;

const BANDS: usize = 22;
const LOWEST_HZ: f32 = 140.0;
const HIGHEST_HZ: f32 = 7500.0;
const DAMPING: f32 = 0.28;
/// 和音を置く高さ。声の通り道の響きが分かるように、低めから積む。
const REGISTER: i32 = 50;
const VOICES: usize = 5;
/// 息だけの音(サ行、タ行など)は、これより低い帯をほとんど含まない。
const CHEST_HZ: f32 = 1300.0;
/// 低い帯の割合がこの間にある時に、和音から息の音へ移る。
const CHEST_SHARE: [f32; 2] = [0.12, 0.35];
/// 声のある音にも、高い帯には少しだけ息を混ぜる。
const BREATH_HZ: f32 = 3000.0;
const BREATH: f32 = 0.3;
const HISS: f32 = 0.7;
/// 言葉の決め手になる帯を持ち上げる。和音の音は高いほど弱いので、そのままでは埋もれる。
const PRESENCE_FROM_HZ: f32 = 700.0;
const PRESENCE_TO_HZ: f32 = 4000.0;
const ATTACK_SECONDS: f32 = 0.003;
const RELEASE_SECONDS: f32 = 0.03;
/// 同じ強さで続く音は、この長さで慣れて聞こえなくなる。スピーカーから回り込んだ音が居座らない。
const HABIT_SECONDS: f32 = 1.5;
const HABIT: f32 = 0.85;
/// 声の大きさをそろえる速さと、小さい声を持ち上げる上限。
const LEVEL_SECONDS: f32 = 0.8;
const QUIETEST_VOICE: f32 = 0.012;
const GAIN: f32 = 6.0;

struct Band {
    /// 2 つ続けて通し、隣の帯との境目を鋭くする。
    voice: [Filter; 2],
    tone: [Filter; 2],
    /// 声の、この帯の強さ。
    now: f32,
    usual: f32,
    breath: f32,
    presence: f32,
    is_chest: bool,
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
    /// 今の声が、息だけの音か(0〜1)。
    hiss: f32,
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
                    std::array::from_fn(|_| {
                        let mut filter = Filter::default();
                        filter.set_cutoff(hz, sample_rate);
                        filter
                    })
                };
                Band {
                    voice: filter(),
                    tone: filter(),
                    now: 0.0,
                    usual: 0.0,
                    breath: if hz > BREATH_HZ { BREATH } else { 0.0 },
                    presence: (hz.clamp(PRESENCE_FROM_HZ, PRESENCE_TO_HZ) / PRESENCE_FROM_HZ)
                        .sqrt(),
                    is_chest: hz < CHEST_HZ,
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
            hiss: 0.0,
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

        let (mut sung, mut loudness, mut chest) = (0.0, 0.0, 0.0);
        for band in &mut self.bands {
            let heard = narrow(&mut band.voice, voice).abs();
            let rate = if heard > band.now {
                self.attack
            } else {
                self.release
            };
            band.now = flush(band.now + (heard - band.now) * rate);
            band.usual = flush(band.usual + (band.now - band.usual) * self.habit);
            let fresh = (band.now - band.usual * HABIT).max(0.0);
            loudness += fresh;
            if band.is_chest {
                chest += fresh;
            }
            let voiced = tone * band.presence + noise * band.breath;
            let source = voiced + (noise * HISS - voiced) * self.hiss;
            sung += narrow(&mut band.tone, source) * fresh;
        }
        let [least, most] = CHEST_SHARE;
        self.hiss = if loudness > QUIETEST_VOICE {
            ((most - chest / loudness) / (most - least)).clamp(0.0, 1.0)
        } else {
            0.0
        };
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

fn narrow(filters: &mut [Filter; 2], sample: f32) -> f32 {
    filters.iter_mut().fold(sample, |sample, filter| {
        filter.process(sample, DAMPING).band * DAMPING
    })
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

    /// 声帯の音を、口の形に当たる 3 つの響きに通した、母音のような音。
    fn vowel(formants: [f32; 3], pitch: f32) -> Vec<f32> {
        let mut mouth = formants.map(|hz| {
            let mut filter = Filter::default();
            filter.set_cutoff(hz, RATE as f32);
            filter
        });
        (0..RATE / 2)
            .map(|i| {
                let pulse = 1.0 - 2.0 * (i as f32 * pitch / RATE as f32 % 1.0);
                let sum: f32 = mouth
                    .iter_mut()
                    .map(|f| f.process(pulse, 0.12).band * 0.12)
                    .sum();
                sum * 0.3
            })
            .collect()
    }

    fn consonant() -> Vec<f32> {
        let mut noise = Random::new(7);
        let mut high = Filter::default();
        high.set_cutoff(4500.0, RATE as f32);
        (0..RATE / 2)
            .map(|_| high.process(noise.next() * 2.0 - 1.0, 0.7).band * 0.05)
            .collect()
    }

    fn sing(voice: &[f32]) -> Vec<f32> {
        let mut vocoder = vocoder();
        voice
            .iter()
            .map(|s| vocoder.next_sample(*s))
            .skip(RATE / 10)
            .collect()
    }

    /// 高さごとの強さ(dB)。
    fn colors(samples: &[f32]) -> Vec<f32> {
        (0..15)
            .map(|i| {
                let mut filters = [Filter::default(), Filter::default()];
                let hz = 250.0 * 2.0_f32.powf(i as f32 / 3.0);
                filters
                    .iter_mut()
                    .for_each(|f| f.set_cutoff(hz, RATE as f32));
                let part: Vec<f32> = samples
                    .iter()
                    .map(|s| {
                        filters
                            .iter_mut()
                            .fold(*s, |s, f| f.process(s, 0.23).band * 0.23)
                    })
                    .collect();
                20.0 * rms(&part).max(1e-6).log10()
            })
            .collect()
    }

    fn difference(a: &[f32], b: &[f32]) -> f32 {
        let gaps: Vec<f32> = colors(a)
            .iter()
            .zip(colors(b))
            .map(|(a, b)| a - b)
            .collect();
        let middle = gaps.iter().sum::<f32>() / gaps.len() as f32;
        rms(&gaps.iter().map(|gap| gap - middle).collect::<Vec<_>>())
    }

    const VOWELS: [[f32; 3]; 5] = [
        [800.0, 1200.0, 2500.0],
        [300.0, 2300.0, 3000.0],
        [350.0, 1300.0, 2300.0],
        [500.0, 1900.0, 2500.0],
        [500.0, 850.0, 2500.0],
    ];

    #[test]
    fn different_vowels_still_sound_different() {
        let sung = VOWELS.map(|formants| sing(&vowel(formants, 130.0)));
        let mut gaps = Vec::new();
        for a in 0..VOWELS.len() {
            for b in 0..a {
                gaps.push(difference(&sung[a], &sung[b]));
            }
        }
        let middle = gaps.iter().sum::<f32>() / gaps.len() as f32;
        assert!(middle > 4.5, "{middle} dB");
        assert!(gaps.iter().all(|gap| *gap > 2.0), "{gaps:?}");
    }

    #[test]
    fn only_breathy_consonants_turn_into_noise() {
        let hiss = |voice: &[f32]| {
            let mut vocoder = vocoder();
            let follow = |s: &f32| {
                vocoder.next_sample(*s);
                vocoder.hiss
            };
            voice.iter().map(follow).collect::<Vec<_>>()
        };
        let consonant = hiss(&consonant());
        assert!(consonant[RATE / 200..].iter().all(|h| *h > 0.9));
        // 低い声から、子どもの高い声まで。
        for (scale, pitch) in [(1.0, 110.0), (1.17, 230.0), (1.3, 300.0)] {
            for formants in VOWELS {
                let vowel = hiss(&vowel(formants.map(|hz| hz * scale), pitch));
                assert!(
                    vowel[RATE / 10..].iter().all(|h| *h < 0.1),
                    "{formants:?} at {pitch}"
                );
            }
        }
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

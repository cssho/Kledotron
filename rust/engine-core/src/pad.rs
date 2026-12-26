use crate::dsp::{pan_gains, Filter, Oscillator, Random, SILENCE};
use crate::harmony::MAX_PAD_VOICES;
use crate::patch::PadSound;
use crate::quantizer::midi_to_hz;

/// 声部ごとに 2 つ持ち、前の音を消しながら次の音を重ねる。
const LAYERS: usize = 2;
/// 声部の左右の位置。低音は真ん中に置く。
const PANS: [f32; MAX_PAD_VOICES] = [0.0, -0.5, 0.6, -0.15, 0.35, -0.3];
const SOFT_GLIDE: f32 = 0.001;
/// 打ち直した時に、一瞬だけ明るくする幅(オクターブ)と、その長さ。
const ACCENT_OCTAVES: f32 = 1.0;
const ACCENT_SECONDS: f32 = 0.25;

struct Layer {
    oscillators: [Oscillator; 2],
    level: f32,
    target: f32,
}

/// 土台の和音を鳴らす持続音。
pub struct Pad {
    sample_rate: f32,
    layers: [[Layer; LAYERS]; MAX_PAD_VOICES],
    /// 声部ごとの、今鳴っている側と、その音。
    current: [(usize, i32); MAX_PAD_VOICES],
    filters: [Filter; 2],
    gains: [[f32; 2]; MAX_PAD_VOICES],
    accent: f32,
    accent_target: f32,
    soft: f32,
}

impl Pad {
    pub fn new(sample_rate: f32) -> Self {
        // 位相をばらばらにして、鳴り始めに波形の山がそろわないようにする。
        let mut random = Random::new(0x51F1_5EED);
        Self {
            sample_rate,
            layers: std::array::from_fn(|_| {
                std::array::from_fn(|_| Layer {
                    oscillators: std::array::from_fn(|_| Oscillator::with_phase(random.next())),
                    level: 0.0,
                    target: 0.0,
                })
            }),
            current: [(0, i32::MIN); MAX_PAD_VOICES],
            filters: Default::default(),
            gains: PANS.map(pan_gains),
            accent: 0.0,
            accent_target: 0.0,
            soft: 0.0,
        }
    }

    /// 和音を変える。同じ音が続く声部は、そのまま伸ばす。音量が 0 の声部は消える。
    /// `restrike` なら、同じ音の声部も鳴らし直す。
    pub fn play(
        &mut self,
        notes: &[i32; MAX_PAD_VOICES],
        levels: &[f32; MAX_PAD_VOICES],
        sound: &PadSound,
        restrike: bool,
    ) {
        for (voice, layers) in self.layers.iter_mut().enumerate() {
            let (side, note) = &mut self.current[voice];
            if levels[voice] > 0.0 && (restrike || *note != notes[voice]) {
                layers[*side].target = 0.0;
                *side = 1 - *side;
                *note = notes[voice];
                let (hz, ratio) = (midi_to_hz(*note), (sound.detune / 24.0).exp2());
                let [low, high] = &mut layers[*side].oscillators;
                low.set_frequency(hz / ratio, self.sample_rate);
                high.set_frequency(hz * ratio, self.sample_rate);
            }
            layers[*side].target = levels[voice];
        }
    }

    /// 打ち直したことが分かるように、一瞬だけ明るくする。
    pub fn accent(&mut self) {
        self.accent_target = 1.0;
    }

    pub fn rest(&mut self) {
        for layer in self.layers.iter_mut().flatten() {
            layer.target = 0.0;
        }
    }

    /// `cutoff_octaves` は、カットオフ周波数の 2 を底とする対数。
    pub fn control(&mut self, cutoff_octaves: f32, frames: usize) {
        let seconds = frames as f32 / self.sample_rate;
        self.accent += (self.accent_target - self.accent) * 0.1;
        self.accent_target *= (-seconds / ACCENT_SECONDS).exp();
        let cutoff = (cutoff_octaves + self.accent * ACCENT_OCTAVES).exp2();
        for filter in &mut self.filters {
            filter.set_cutoff(cutoff, self.sample_rate);
        }
    }

    pub fn next_frame(
        &mut self,
        attack_rate: f32,
        release_rate: f32,
        sound: &PadSound,
    ) -> [f32; 2] {
        self.soft += (sound.soft - self.soft) * SOFT_GLIDE;
        let mut mix = [0.0; 2];
        for (layers, gains) in self.layers.iter_mut().zip(&self.gains) {
            let mut sum = 0.0;
            for layer in layers {
                if layer.target == 0.0 && layer.level < SILENCE {
                    layer.level = 0.0;
                    continue;
                }
                let rate = if layer.target > layer.level {
                    attack_rate
                } else {
                    release_rate
                };
                layer.level += (layer.target - layer.level) * rate;
                let [a, b] = &mut layer.oscillators;
                sum += (a.next(self.soft) + b.next(self.soft)) * layer.level;
            }
            mix[0] += sum * gains[0];
            mix[1] += sum * gains[1];
        }
        let [left, right] = &mut self.filters;
        [
            left.process(mix[0], sound.damping).low,
            right.process(mix[1], sound.damping).low,
        ]
    }
}

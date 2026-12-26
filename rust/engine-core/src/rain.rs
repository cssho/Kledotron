use crate::dsp::{decay_factor, flush, pan_gains, Filter, Random};
use std::f32::consts::TAU;

const DROPS: usize = 10;
const BED_GAIN: f32 = 0.24;
const DROP_GAIN: f32 = 0.75;
/// 普段の、1 秒あたりの雨粒の数。
const DROPS_PER_SECOND: f32 = 14.0;
/// 強さを端まで動かした時に、雨粒の数と雨音の大きさが変わる幅(オクターブ)。
const DROP_RANGE: f32 = 3.0;
const BED_RANGE: f32 = 2.8;

/// 減衰する正弦波。1 フレームあたり掛け算 2 回で済む。
#[derive(Clone, Copy, Default)]
struct Drop {
    previous: [f32; 2],
    coefficients: [f32; 2],
    gains: [f32; 2],
}

/// 雨の音。さらさらと続く音と、粒の音を重ねる。拍とは関係のない背景の音。
pub struct Rain {
    sample_rate: f32,
    drops: [Drop; DROPS],
    next_drop: usize,
    filters: [Filter; 2],
    random: Random,
    chance: f32,
    bed: f32,
}

impl Rain {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            drops: [Drop::default(); DROPS],
            next_drop: 0,
            filters: Default::default(),
            random: Random::new(0x7A11_0C3D),
            chance: 0.0,
            bed: 0.0,
        }
    }

    /// `strength` は雨の強さ(-1〜+1)。0 で普段の雨。
    pub fn control(&mut self, strength: f32) {
        self.chance = DROPS_PER_SECOND * (strength * DROP_RANGE).exp2() / self.sample_rate;
        self.bed = BED_GAIN * (strength * BED_RANGE).exp2();
        for filter in &mut self.filters {
            // 強い雨ほど、低い音まで含んだ「ザー」という音になる。
            filter.set_cutoff(3200.0 - 1400.0 * strength, self.sample_rate);
        }
    }

    pub fn next_frame(&mut self) -> [f32; 2] {
        if self.random.next() < self.chance {
            self.start_drop();
        }
        let mut out = [0.0; 2];
        for (out, filter) in out.iter_mut().zip(&mut self.filters) {
            let noise = self.random.next() * 2.0 - 1.0;
            *out = filter.process(noise, 1.6).band * self.bed;
        }
        for drop in &mut self.drops {
            let [a, b] = drop.previous;
            let sample = flush(a * drop.coefficients[0] - b * drop.coefficients[1]);
            drop.previous = [sample, a];
            out[0] += sample * drop.gains[0];
            out[1] += sample * drop.gains[1];
        }
        out
    }

    fn start_drop(&mut self) {
        let drop = &mut self.drops[self.next_drop];
        // まだ鳴っている粒を切ると、クリック音になる。
        if drop.previous[0].abs() + drop.previous[1].abs() > 1.0e-3 {
            return;
        }
        self.next_drop = (self.next_drop + 1) % DROPS;
        let hz = 1100.0 * (self.random.next() * 2.0).exp2();
        let decay = decay_factor(0.004 + 0.012 * self.random.next(), self.sample_rate);
        let angle = TAU * hz / self.sample_rate;
        let level = self.random.next();
        *drop = Drop {
            previous: [angle.sin() * decay, 0.0],
            coefficients: [2.0 * decay * angle.cos(), decay * decay],
            gains: pan_gains(self.random.next() * 1.6 - 0.8)
                .map(|g| g * DROP_GAIN * (0.15 + 0.85 * level * level)),
        };
    }
}

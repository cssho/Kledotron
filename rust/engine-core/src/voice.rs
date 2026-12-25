use std::f32::consts::PI;

const ATTACK_SECONDS: f32 = 0.006;
const DECAY_SECONDS: f32 = 0.28;
const CUTOFF_MIN_HZ: f32 = 350.0;
const CUTOFF_SWEEP_HZ: f32 = 2600.0;
/// フィルターが安定して働く、サンプルレートに対する上限。
const CUTOFF_MAX_RATIO: f32 = 0.45;
const FILTER_DAMPING: f32 = 1.2;
/// これより小さい余韻は 0 にして、非正規化数による負荷を避ける。
const SILENCE: f32 = 1.0e-5;

/// 単音のボイス。ノコギリ波、ローパスフィルター、減衰エンベロープ。
pub struct Voice {
    sample_rate: f32,
    phase: f32,
    phase_step: f32,
    attacking: bool,
    level: f32,
    attack_step: f32,
    decay_factor: f32,
    filter_low: f32,
    filter_band: f32,
}

impl Voice {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            phase: 0.0,
            phase_step: 0.0,
            attacking: false,
            level: 0.0,
            attack_step: 1.0 / (ATTACK_SECONDS * sample_rate),
            decay_factor: (-1.0 / (DECAY_SECONDS * sample_rate)).exp(),
            filter_low: 0.0,
            filter_band: 0.0,
        }
    }

    /// 前の音が残っていても、位相と音量を引き継ぐのでクリック音が出ない。
    pub fn note_on(&mut self, frequency: f32) {
        self.phase_step = frequency / self.sample_rate;
        self.attacking = true;
    }

    /// 最後に鳴らした音の周波数。まだ鳴らしていなければ `None`。
    #[cfg(test)]
    pub fn frequency(&self) -> Option<f32> {
        (self.phase_step > 0.0).then_some(self.phase_step * self.sample_rate)
    }

    /// `brightness` は、フィルターの明るさをずらすオクターブ数。0 で元の音色。
    pub fn next_sample(&mut self, brightness: f32) -> f32 {
        self.advance_envelope();
        let oscillator = self.next_saw();
        self.low_pass(oscillator, brightness) * self.level
    }

    fn advance_envelope(&mut self) {
        if self.attacking {
            self.level += self.attack_step;
            if self.level >= 1.0 {
                self.level = 1.0;
                self.attacking = false;
            }
        } else {
            self.level *= self.decay_factor;
            if self.level < SILENCE {
                self.level = 0.0;
            }
        }
    }

    /// 段差を PolyBLEP でならし、折り返しノイズを抑えたノコギリ波。
    fn next_saw(&mut self) -> f32 {
        let (t, dt) = (self.phase, self.phase_step);
        self.phase += dt;
        if self.phase >= 1.0 {
            self.phase -= 1.0;
        }
        let correction = if t < dt {
            let x = t / dt;
            2.0 * x - x * x - 1.0
        } else if t > 1.0 - dt {
            let x = (t - 1.0) / dt;
            x * x + 2.0 * x + 1.0
        } else {
            0.0
        };
        2.0 * t - 1.0 - correction
    }

    /// 音量に合わせて明るさが変わる、12 dB/oct の状態変数フィルター(TPT 形)。
    fn low_pass(&mut self, input: f32, brightness: f32) -> f32 {
        let cutoff = ((CUTOFF_MIN_HZ + CUTOFF_SWEEP_HZ * self.level * self.level)
            * brightness.exp2())
        .min(self.sample_rate * CUTOFF_MAX_RATIO);
        let g = (PI * cutoff / self.sample_rate).tan();
        let a1 = 1.0 / (1.0 + g * (g + FILTER_DAMPING));
        let high_input = input - self.filter_low;
        let band = a1 * (self.filter_band + g * high_input);
        let low = self.filter_low + g * band;
        self.filter_band = 2.0 * band - self.filter_band;
        self.filter_low = 2.0 * low - self.filter_low;
        low
    }
}

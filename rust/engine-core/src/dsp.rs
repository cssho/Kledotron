//! 複数のブロックで使う、小さな部品。

use std::f32::consts::PI;

/// 重い計算をする間隔(フレーム)。間は直線でつなぐ。
pub const CONTROL_FRAMES: usize = 16;

/// これより小さい余韻は 0 にして、非正規化数による負荷を避ける。
pub const SILENCE: f32 = 1.0e-5;

/// 目標値に滑らかに近づく値。`retarget` を [`CONTROL_FRAMES`] ごとに呼ぶ。
pub struct Smoothed {
    value: f32,
    step: f32,
    rate: f32,
}

impl Smoothed {
    /// これより近づいたら目標値に一致させる。
    const SNAP: f32 = 1.0e-5;

    pub fn new(sample_rate: f32, seconds: f32) -> Self {
        Self {
            value: 0.0,
            step: 0.0,
            rate: 1.0 - (-(CONTROL_FRAMES as f32) / (seconds * sample_rate)).exp(),
        }
    }

    pub fn jump_to(&mut self, target: f32) {
        self.value = target;
        self.step = 0.0;
    }

    pub fn retarget(&mut self, target: f32) {
        let distance = target - self.value;
        if distance.abs() < Self::SNAP {
            self.jump_to(target);
        } else {
            self.step = distance * self.rate / CONTROL_FRAMES as f32;
        }
    }

    pub fn advance(&mut self) -> f32 {
        self.value += self.step;
        self.value
    }

    pub fn value(&self) -> f32 {
        self.value
    }
}

/// フィルターの 3 つの出力。
pub struct Bands {
    pub low: f32,
    pub band: f32,
    pub high: f32,
}

/// 12 dB/oct の状態変数フィルター(TPT 形)。
#[derive(Default)]
pub struct Filter {
    low: f32,
    band: f32,
    g: f32,
    g_step: f32,
}

impl Filter {
    /// フィルターが安定して働く、サンプルレートに対する上限。
    const CUTOFF_MAX_RATIO: f32 = 0.45;

    /// 次の [`CONTROL_FRAMES`] の間に、このカットオフへ移る。
    pub fn set_cutoff(&mut self, cutoff_hz: f32, sample_rate: f32) {
        let cutoff = cutoff_hz.min(sample_rate * Self::CUTOFF_MAX_RATIO);
        let g = (PI * cutoff / sample_rate).tan();
        if self.g == 0.0 {
            self.g = g;
        }
        self.g_step = (g - self.g) / CONTROL_FRAMES as f32;
    }

    /// `damping` は小さいほど、カットオフ付近が強調される。
    pub fn process(&mut self, input: f32, damping: f32) -> Bands {
        self.g += self.g_step;
        let g = self.g;
        let a1 = 1.0 / (1.0 + g * (g + damping));
        let band = a1 * (self.band + g * (input - self.low));
        let low = self.low + g * band;
        self.band = flush(2.0 * band - self.band);
        self.low = flush(2.0 * low - self.low);
        Bands {
            low,
            band,
            high: input - damping * band - low,
        }
    }
}

/// 遅延用のバッファ。
///
/// `vec![0.0; n]` は、初めて触るまで OS がメモリを割り当てない。音声処理の途中で
/// 待たされないように、ここで全体に書き込んでおく。
pub fn silent_buffer<T: Copy + Default>(frames: usize) -> Vec<T> {
    let mut buffer = Vec::with_capacity(frames);
    buffer.resize_with(frames, || std::hint::black_box(T::default()));
    buffer
}

pub fn flush(value: f32) -> f32 {
    if value.abs() < 1.0e-15 {
        0.0
    } else {
        value
    }
}

/// ノコギリ波と三角波を混ぜられる発振器。
#[derive(Default)]
pub struct Oscillator {
    phase: f32,
    step: f32,
}

impl Oscillator {
    pub fn with_phase(phase: f32) -> Self {
        Self { phase, step: 0.0 }
    }

    pub fn set_frequency(&mut self, frequency: f32, sample_rate: f32) {
        self.step = frequency / sample_rate;
    }

    /// `soft` が 0 ならノコギリ波、1 なら三角波。
    pub fn next(&mut self, soft: f32) -> f32 {
        let t = self.phase;
        self.phase += self.step;
        if self.phase >= 1.0 {
            self.phase -= 1.0;
        }
        let saw = 2.0 * t - 1.0 - poly_blep(t, self.step);
        let triangle = 1.0 - 4.0 * (t - 0.5).abs();
        saw + (triangle - saw) * soft
    }
}

/// 波形の段差をならし、折り返しノイズを抑える補正。
pub fn poly_blep(t: f32, dt: f32) -> f32 {
    if t < dt {
        let x = t / dt;
        2.0 * x - x * x - 1.0
    } else if t > 1.0 - dt {
        let x = (t - 1.0) / dt;
        x * x + 2.0 * x + 1.0
    } else {
        0.0
    }
}

/// 確保のいらない簡単な擬似乱数(xorshift)。
#[derive(Clone, Copy)]
pub struct Random(u32);

impl Random {
    pub fn new(seed: u32) -> Self {
        Self(seed | 1)
    }

    /// 0 以上 1 未満。
    pub fn next(&mut self) -> f32 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 17;
        self.0 ^= self.0 << 5;
        (self.0 >> 8) as f32 / (1 << 24) as f32
    }
}

/// 左右の音量。`pan` は -1(左)〜+1(右)。
pub fn pan_gains(pan: f32) -> [f32; 2] {
    let angle = (pan + 1.0) * PI / 4.0;
    [angle.cos(), angle.sin()]
}

/// 1 秒あたりの減り方を、1 フレームごとの係数に直す。
pub fn decay_factor(seconds: f32, sample_rate: f32) -> f32 {
    (-1.0 / (seconds * sample_rate)).exp()
}

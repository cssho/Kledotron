use crate::dsp::{flush, silent_buffer, Random};

/// 一番低い音の高さ(Hz)。バッファの長さを決める。
const LOWEST_HZ: f32 = 40.0;
/// はじく位置。弦の端からの割合で、小さいほど硬い音になる。
const PICK_POSITION: f32 = 0.13;
/// 1 周ごとに高い音を削る量。
const LOSS: f32 = 0.32;
/// はじいた時の、雑音の丸さ。
const PICK_SOFTNESS: f32 = 0.45;
const GAIN: f32 = 1.9;
/// どの音も同じ雑音ではじく。くり返す録音の両端で、同じ音になる。
const PICK_SEED: u32 = 0x2C1B_3C6D;

/// はじいた弦。雑音を 1 周期分の長さの輪に入れ、回るたびに少しずつ丸くする。
pub struct PluckedString {
    sample_rate: f32,
    ring: Vec<f32>,
    position: usize,
    /// 1 周の長さ(フレーム)。
    period: f32,
    last: f32,
    keep: f32,
    /// 直流を除く。
    drift: f32,
}

impl PluckedString {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            ring: silent_buffer((sample_rate / LOWEST_HZ) as usize + 4),
            position: 0,
            period: 100.0,
            last: 0.0,
            keep: 0.0,
            drift: 0.0,
        }
    }

    /// `seconds` は、余韻が消えるまでの長さ。前の余韻は、新しい音で置き換える。
    pub fn pluck(&mut self, frequency: f32, seconds: f32) {
        // 丸める処理でも `LOSS` 分だけ遅れる。
        let longest = self.ring.len() as f32 - 3.0;
        self.period = (self.sample_rate / frequency - LOSS).clamp(4.0, longest);
        self.keep = 0.001_f32.powf(1.0 / (seconds.max(0.05) * frequency));
        self.last = 0.0;
        self.drift = 0.0;
        self.position = 0;
        let count = self.period.ceil() as usize + 1;
        let pick = ((self.period * PICK_POSITION) as usize).max(1);
        let mut random = Random::new(PICK_SEED);
        let mut soft = 0.0;
        self.ring.fill(0.0);
        let start = self.ring.len() - count;
        for slot in &mut self.ring[start..] {
            soft += (random.next() * 2.0 - 1.0 - soft) * (1.0 - PICK_SOFTNESS);
            *slot = soft;
        }
        // はじいた位置で節になる倍音を抜く。
        for i in (start + pick..self.ring.len()).rev() {
            self.ring[i] -= self.ring[i - pick] * 0.9;
        }
    }

    pub fn next_sample(&mut self) -> f32 {
        let len = self.ring.len();
        let whole = self.period as usize;
        let part = self.period - whole as f32;
        let at = |back: usize| self.ring[(self.position + len - back) % len];
        let delayed = at(whole) + (at(whole + 1) - at(whole)) * part;
        let rounded = delayed + (self.last - delayed) * LOSS;
        self.last = delayed;
        self.ring[self.position] = flush(rounded * self.keep);
        self.position = (self.position + 1) % len;
        self.drift += (rounded - self.drift) * 0.002;
        (rounded - self.drift) * GAIN
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f32 = 48_000.0;

    /// 自己相関が一番大きくなるずれから、高さを測る。
    fn pitch(samples: &[f32], expected: f32) -> f32 {
        let around = RATE / expected;
        let score =
            |lag: usize| -> f32 { samples[lag..].iter().zip(samples).map(|(a, b)| a * b).sum() };
        let best = ((around * 0.9) as usize..(around * 1.1) as usize + 2)
            .max_by(|a, b| score(*a).total_cmp(&score(*b)))
            .unwrap();
        let (a, b, c) = (score(best - 1), score(best), score(best + 1));
        RATE / (best as f32 + 0.5 * (a - c) / (a - 2.0 * b + c))
    }

    #[test]
    fn rings_at_the_written_pitch_and_fades() {
        for frequency in [82.4_f32, 220.0, 440.0, 880.0] {
            let mut string = PluckedString::new(RATE);
            string.pluck(frequency, 2.0);
            let samples: Vec<f32> = (0..RATE as usize * 2)
                .map(|_| string.next_sample())
                .collect();
            let cents = 1200.0 * (pitch(&samples[4_800..14_400], frequency) / frequency).log2();
            assert!(cents.abs() < 8.0, "{frequency}: {cents} cents");
            let loud = |part: &[f32]| part.iter().map(|s| s * s).sum::<f32>();
            assert!(loud(&samples[..9_600]) > 20.0 * loud(&samples[86_400..]));
            assert!(samples.iter().all(|s| s.abs() < 4.0));
        }
    }
}

use crate::dsp::{flush, silent_buffer};
use std::f32::consts::TAU;

const LINES: usize = 8;
/// 48 kHz での各線の長さ。響きが固まらないように、互いに素な値を選ぶ。
const LINE_FRAMES: [f32; LINES] = [
    1433.0, 1601.0, 1867.0, 2053.0, 2251.0, 2399.0, 2617.0, 2903.0,
];
const DIFFUSER_FRAMES: [[f32; 4]; 2] = [[229.0, 173.0, 613.0, 449.0], [241.0, 181.0, 631.0, 467.0]];
const DIFFUSION: f32 = 0.6;
/// 金属的な響きを防ぐために、線の長さをゆっくり揺らす幅と速さ。
const WOBBLE_FRAMES: f32 = 9.0;
const WOBBLE_HZ: f32 = 0.35;
const LOW_CUT_HZ: f32 = 140.0;

struct Ring {
    buffer: Vec<f32>,
    position: usize,
}

impl Ring {
    fn new(frames: f32) -> Self {
        Self {
            buffer: silent_buffer(frames as usize),
            position: 0,
        }
    }

    fn push(&mut self, value: f32) {
        self.buffer[self.position] = flush(value);
        self.position += 1;
        if self.position == self.buffer.len() {
            self.position = 0;
        }
    }

    fn oldest(&self) -> f32 {
        self.buffer[self.position]
    }

    /// 一番古い音から、`frames` だけ新しい所を読む。
    fn after_oldest(&self, frames: f32) -> f32 {
        let whole = frames as usize;
        let len = self.buffer.len();
        let a = self.buffer[(self.position + whole) % len];
        let b = self.buffer[(self.position + whole + 1) % len];
        a + (b - a) * (frames - whole as f32)
    }
}

/// 8 本の遅延線を互いに混ぜて返す、ステレオの残響。
pub struct Reverb {
    sample_rate: f32,
    lines: [Ring; LINES],
    diffusers: [[Ring; 4]; 2],
    damped: [f32; LINES],
    gains: [f32; LINES],
    gain_steps: [f32; LINES],
    damping: f32,
    low_cut: [f32; 2],
    low_cut_rate: f32,
    wobble: [f32; 2],
    wobble_rate: f32,
}

impl Reverb {
    pub fn new(sample_rate: f32) -> Self {
        let scale = sample_rate / 48_000.0;
        Self {
            sample_rate,
            lines: LINE_FRAMES.map(|f| Ring::new(f * scale)),
            diffusers: DIFFUSER_FRAMES.map(|side| side.map(|f| Ring::new(f * scale))),
            damped: [0.0; LINES],
            gains: [0.0; LINES],
            gain_steps: [0.0; LINES],
            damping: 1.0,
            low_cut: [0.0; 2],
            low_cut_rate: 1.0 - (-TAU * LOW_CUT_HZ / sample_rate).exp(),
            wobble: [1.0, 0.0],
            wobble_rate: TAU * WOBBLE_HZ / sample_rate,
        }
    }

    pub fn control(&mut self, seconds: f32, cutoff: f32, frames: usize) {
        for ((gain, step), line) in self.gains.iter().zip(&mut self.gain_steps).zip(&self.lines) {
            let target =
                10.0_f32.powf(-3.0 * line.buffer.len() as f32 / (seconds * self.sample_rate));
            *step = (target - gain) / frames as f32;
        }
        self.damping = 1.0 - (-TAU * cutoff / self.sample_rate).exp();
        // 誤差がたまって揺れの幅が変わらないように、長さを 1 に戻す。
        let [x, y] = self.wobble;
        let length = (x * x + y * y).sqrt();
        self.wobble = [x / length, y / length];
    }

    pub fn process(&mut self, input: [f32; 2]) -> [f32; 2] {
        let mut diffused = [0.0; 2];
        for side in 0..2 {
            self.low_cut[side] =
                flush(self.low_cut[side] + (input[side] - self.low_cut[side]) * self.low_cut_rate);
            let mut signal = input[side] - self.low_cut[side];
            for ring in &mut self.diffusers[side] {
                let delayed = ring.oldest();
                let fed = signal + delayed * DIFFUSION;
                ring.push(fed);
                signal = delayed - fed * DIFFUSION;
            }
            diffused[side] = signal;
        }

        let [x, y] = self.wobble;
        self.wobble = [x - y * self.wobble_rate, y + x * self.wobble_rate];
        let mut sum = 0.0;
        for i in 0..LINES {
            let phase = [x, y, -x, -y][i % 4];
            let sample = self.lines[i].after_oldest(WOBBLE_FRAMES * (1.0 + phase));
            self.damped[i] = flush(self.damped[i] + (sample - self.damped[i]) * self.damping);
            sum += self.damped[i];
        }

        let mut out = [0.0; 2];
        for i in 0..LINES {
            let side = i % 2;
            out[side] += if i % 4 < 2 {
                self.damped[i]
            } else {
                -self.damped[i]
            };
            self.gains[i] += self.gain_steps[i];
            // ハウスホルダー行列。エネルギーを増やさずに、全部の線を混ぜる。
            let mixed = self.damped[i] - sum * (2.0 / LINES as f32);
            self.lines[i].push(diffused[side] * 0.5 + mixed * self.gains[i]);
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dsp::CONTROL_FRAMES;

    fn tail(seconds: f32, length: usize) -> Vec<[f32; 2]> {
        let mut reverb = Reverb::new(48_000.0);
        (0..length)
            .map(|i| {
                if i % CONTROL_FRAMES == 0 {
                    reverb.control(seconds, 16_000.0, CONTROL_FRAMES);
                }
                reverb.process(if (100..4900).contains(&i) {
                    [(i as f32 * 0.05).sin(), (i as f32 * 0.07).sin()]
                } else {
                    [0.0; 2]
                })
            })
            .collect()
    }

    fn rms(frames: &[[f32; 2]]) -> f32 {
        (frames.iter().flatten().map(|s| s * s).sum::<f32>() / frames.len() as f32).sqrt()
    }

    #[test]
    fn longest_tail_always_dies_out() {
        let out = tail(12.0, 48_000 * 20);
        let seconds: Vec<_> = out.chunks(48_000).map(rms).collect();
        assert!(seconds[1..].windows(2).all(|w| w[1] < w[0]), "{seconds:?}");
        assert!(seconds[13] < seconds[1] * 0.003, "{seconds:?}");
    }

    #[test]
    fn tail_length_follows_the_setting() {
        let out = tail(2.0, 48_000 * 4);
        let drop = 20.0 * (rms(&out[106_000..110_800]) / rms(&out[10_000..14_800])).log10();
        assert!((-75.0..-50.0).contains(&drop), "{drop} dB in 2 s");
    }
}

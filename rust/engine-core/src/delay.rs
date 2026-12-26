use crate::dsp::{flush, silent_buffer};
use std::f32::consts::TAU;

const MAX_SECONDS: f32 = 4.0;
/// 間隔が大きく変わる時に、前の間隔の音と入れ替える時間。
const CROSSFADE_SECONDS: f32 = 0.08;

/// 左右に振れるディレイ。
pub struct Delay {
    sample_rate: f32,
    buffer: Vec<[f32; 2]>,
    position: usize,
    frames: f32,
    old_frames: f32,
    /// 1 なら前の間隔、0 なら今の間隔だけを聞かせる。
    crossfade: f32,
    damped: [f32; 2],
    feedback: f32,
    damping: f32,
}

impl Delay {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            buffer: silent_buffer((MAX_SECONDS * sample_rate) as usize),
            position: 0,
            frames: sample_rate * 0.3,
            old_frames: 0.0,
            crossfade: 0.0,
            damped: [0.0; 2],
            feedback: 0.0,
            damping: 1.0,
        }
    }

    /// テンポの揺れには、少しずつ間隔を合わせる。
    pub fn follow(&mut self, frames: f32) {
        self.frames = self.limit(frames);
    }

    /// パッチの切り替えでは、音の高さがうねらないように重ねて入れ替える。
    pub fn switch_to(&mut self, frames: f32) {
        self.old_frames = self.frames;
        self.crossfade = 1.0;
        self.frames = self.limit(frames);
    }

    /// 前の間隔の音と入れ替えている途中か。この間に、もう一度入れ替えると音が跳ぶ。
    pub fn is_switching(&self) -> bool {
        self.crossfade > 0.0
    }

    pub fn control(&mut self, feedback: f32, cutoff: f32) {
        self.feedback = feedback;
        self.damping = 1.0 - (-TAU * cutoff / self.sample_rate).exp();
    }

    pub fn process(&mut self, input: [f32; 2]) -> [f32; 2] {
        let mut out = self.read(self.frames);
        if self.crossfade > 0.0 {
            let old = self.read(self.old_frames);
            for (o, old) in out.iter_mut().zip(old) {
                *o += (old - *o) * self.crossfade;
            }
            self.crossfade -= 1.0 / (CROSSFADE_SECONDS * self.sample_rate);
        }
        for (damped, out) in self.damped.iter_mut().zip(out) {
            *damped = flush(*damped + (out - *damped) * self.damping);
        }
        // 左の音は次に右へ、右の音は次に左へ返す。
        self.buffer[self.position] = [
            (input[0] + input[1]) * 0.5 + self.damped[1] * self.feedback,
            self.damped[0] * self.feedback.max(0.3),
        ];
        self.position = (self.position + 1) % self.buffer.len();
        out
    }

    fn limit(&self, frames: f32) -> f32 {
        frames.clamp(1.0, self.buffer.len() as f32 - 2.0)
    }

    fn read(&self, frames: f32) -> [f32; 2] {
        let len = self.buffer.len();
        let whole = frames as usize;
        let fraction = frames - whole as f32;
        let newer = self.buffer[(self.position + len - whole) % len];
        let older = self.buffer[(self.position + len - whole - 1) % len];
        [0, 1].map(|i| newer[i] + (older[i] - newer[i]) * fraction)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn echoes_alternate_sides_and_die_out() {
        let mut delay = Delay::new(48_000.0);
        delay.follow(1000.0);
        delay.control(0.85, 16_000.0);
        let out: Vec<_> = (0..200_000)
            .map(|i| delay.process([if i == 0 { 1.0 } else { 0.0 }; 2]))
            .collect();
        assert!((out[1000][0] - 1.0).abs() < 1e-3 && out[1000][1] == 0.0);
        assert!(out[1999..2010].iter().any(|f| f[1] > 0.3));
        assert!(out[150_000..].iter().flatten().all(|s| s.abs() < 1e-4));
    }
}

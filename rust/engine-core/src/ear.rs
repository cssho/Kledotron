//! マイクの音を、入力のスレッドから音声コールバックへロックなしで渡す。

use crate::modulation::AtomicF32;
use std::sync::atomic::{AtomicU32, Ordering};

const LENGTH: usize = 16_384;
/// 読む位置を、届いた所からこれより遅らせない(秒)。
const MOST_LAG_SECONDS: f32 = 0.05;
const LEAST_LAG_SECONDS: f32 = 0.004;
const LAG_STEP_SECONDS: f32 = 0.004;
/// これだけ届かなければ、マイクが止まったとみなす(秒)。
const STOPPED_SECONDS: f32 = 0.1;
/// 遅れが、目標よりこれだけ増えたら詰める(秒)。
const SLACK_SECONDS: f32 = 0.025;

/// 書くのは 1 つのスレッドだけ。読むのも 1 つの [`Ear`] だけ。
pub struct VoiceRing {
    samples: [AtomicF32; LENGTH],
    written: AtomicU32,
    rate: AtomicU32,
}

impl VoiceRing {
    pub(crate) const fn new() -> Self {
        Self {
            samples: [const { AtomicF32::zero() }; LENGTH],
            written: AtomicU32::new(0),
            rate: AtomicU32::new(0),
        }
    }

    pub fn push(&self, samples: &[f32], rate: u32) {
        self.rate.store(rate, Ordering::Relaxed);
        let mut written = self.written.load(Ordering::Relaxed);
        for sample in samples {
            self.samples[written as usize % LENGTH].store(*sample);
            written = written.wrapping_add(1);
        }
        self.written.store(written, Ordering::Release);
    }
}

/// 音声側の読み手。入力と出力の速さの違いと、届き方のむらを吸収する。
pub struct Ear {
    sample_rate: f32,
    index: u32,
    fraction: f32,
    step: f32,
    lag: f32,
    seen: u32,
    /// 新しい音が届いていない長さ(秒)。
    waited: f32,
    is_hearing: bool,
}

impl Ear {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            index: 0,
            fraction: 0.0,
            step: 1.0,
            lag: LEAST_LAG_SECONDS,
            seen: 0,
            waited: 0.0,
            is_hearing: false,
        }
    }

    /// 次の `frames` を読む準備をする。足りない時は、その間を無音にする。
    pub fn prepare(&mut self, ring: &VoiceRing, frames: usize) {
        let written = ring.written.load(Ordering::Acquire);
        let rate = ring.rate.load(Ordering::Relaxed) as f32;
        if written == self.seen {
            self.waited += frames as f32 / self.sample_rate;
        } else {
            self.waited = 0.0;
        }
        self.seen = written;
        if self.waited > STOPPED_SECONDS || rate == 0.0 {
            self.is_hearing = false;
            self.lag = LEAST_LAG_SECONDS;
            return;
        }
        self.step = rate / self.sample_rate;
        let needed = frames as f32 * self.step + 2.0;
        let ready = written.wrapping_sub(self.index) as i32 as f32;
        let most = needed + (self.lag + SLACK_SECONDS) * rate;
        if self.is_hearing && (needed..=most).contains(&ready) {
            return;
        }
        if self.is_hearing && ready < needed {
            // 届き方にむらがある。次からは、もう少し余裕を持って読む。
            self.lag = (self.lag + LAG_STEP_SECONDS).min(MOST_LAG_SECONDS);
        }
        let behind = needed + self.lag * rate;
        self.is_hearing = behind < LENGTH as f32 / 2.0;
        self.index = written.wrapping_sub(behind as u32);
        self.fraction = 0.0;
    }

    pub fn next(&mut self, ring: &VoiceRing) -> f32 {
        if !self.is_hearing {
            return 0.0;
        }
        let at = |index: u32| ring.samples[index as usize % LENGTH].load();
        let (now, after) = (at(self.index), at(self.index.wrapping_add(1)));
        let sample = now + (after - now) * self.fraction;
        self.fraction += self.step;
        let whole = self.fraction as u32;
        self.index = self.index.wrapping_add(whole);
        self.fraction -= whole as f32;
        if sample.is_finite() {
            sample
        } else {
            0.0
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 入力は `burst` ずつ、出力は `block` ずつ進める。
    fn listen(input_rate: u32, burst: usize, block: usize) -> Vec<f32> {
        let ring = VoiceRing::new();
        let mut ear = Ear::new(48_000.0);
        let (mut made, mut heard) = (0_usize, Vec::new());
        while heard.len() < 96_000 {
            let due = (heard.len() + block) as f64 / 48_000.0 * f64::from(input_rate);
            while made + burst <= due as usize {
                let part: Vec<f32> = (made..made + burst)
                    .map(|i| (i as f32 / input_rate as f32 * 440.0 * std::f32::consts::TAU).sin())
                    .collect();
                ring.push(&part, input_rate);
                made += burst;
            }
            ear.prepare(&ring, block);
            heard.extend((0..block).map(|_| ear.next(&ring)));
        }
        heard
    }

    #[test]
    fn the_voice_arrives_without_gaps_at_any_rate() {
        for (rate, burst, block) in [
            (48_000, 96, 192),
            (48_000, 960, 192),
            (44_100, 441, 240),
            (16_000, 320, 96),
        ] {
            let heard = listen(rate, burst, block);
            // 余裕の長さが決まった後は、途切れない。
            let settled = &heard[48_000..];
            let most = settled
                .windows(2)
                .map(|w| (w[1] - w[0]).abs())
                .fold(0.0, f32::max);
            assert!(most < 0.12, "{rate} {burst} {block}: {most}");
            let rises = settled
                .windows(2)
                .filter(|w| w[0] < 0.0 && w[1] >= 0.0)
                .count();
            assert!((438..=442).contains(&rises), "{rises}");
        }
    }

    #[test]
    fn nothing_is_heard_after_the_microphone_stops() {
        let ring = VoiceRing::new();
        let mut ear = Ear::new(48_000.0);
        ring.push(&[0.5; 4800], 48_000);
        for _ in 0..50 {
            ear.prepare(&ring, 192);
            for _ in 0..192 {
                ear.next(&ring);
            }
        }
        ear.prepare(&ring, 192);
        assert_eq!(ear.next(&ring), 0.0);
    }
}

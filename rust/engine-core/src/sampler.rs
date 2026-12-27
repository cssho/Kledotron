//! 録った音やファイルの音を、曲の中で鳴らす。
//!
//! 音は [`SampleBank`] に置き、パッチは名前から作った番号で指す。書くのは画面側、読むのは音声側。

use crate::dsp::{decay_factor, Filter, CONTROL_FRAMES};
use crate::modulation::AtomicF32;
use crate::patch::{SampleSlot, SAMPLES};
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Mutex, OnceLock};

/// 1 つの音に入る長さ(フレーム)。48 kHz で 8 秒。これより長い分は捨てる。
pub const MAX_SAMPLE_FRAMES: usize = 8 * 48_000;
/// 今の曲、次の曲、編集中の音が、同時に入る数。
const BUFFERS: usize = SAMPLES * 3;

const ATTACK_SECONDS: f32 = 0.001;
const END_FADE_SECONDS: f32 = 0.004;
/// 鳴らし直しと曲の切り替えで、前の音を消す長さ。
const RELEASE_SECONDS: f32 = 0.02;
/// 余韻がこの長さなら、音の終わりまで弱めずに鳴らす。
const FULL_DECAY_SECONDS: f32 = 8.0;
const DAMPING: f32 = 1.4;
/// 流す時に、終わりと頭を重ねる長さ。短い音では、全体に対する割合で決める。
const OVERLAP_SECONDS: f32 = 1.0;
const MOST_OVERLAP: f64 = 0.25;
/// 音が終わってから、フィルターの余韻を待つ長さ。
const TAIL_SECONDS: f32 = 0.05;
/// 同じ音を続けて打った時に、消えていく方と重なる分。
const VOICES: usize = 2;

/// 名前から作る番号。0 は「音なし」に使う。
pub(crate) fn sample_id(name: &str) -> u32 {
    if name.is_empty() {
        return 0;
    }
    let hash = name.bytes().fold(0x811C_9DC5_u32, |hash, byte| {
        (hash ^ u32::from(byte)).wrapping_mul(0x0100_0193)
    });
    hash.max(1)
}

struct Buffer {
    /// 初めて使う時に、画面側が確保する。
    samples: OnceLock<Box<[AtomicF32]>>,
    /// 書いている途中と、空の時は 0。
    id: AtomicU32,
    /// 書き換えるたびに増える。鳴らしている途中で変わったら、その音を止める。
    generation: AtomicU32,
    length: AtomicU32,
    rate: AtomicU32,
}

/// 読み込んだ音の置き場。音声側はロックを取らない。
pub struct SampleBank {
    buffers: [Buffer; BUFFERS],
    /// 最後に使った順番。書く側どうしの順番待ちを兼ね、音声側は触らない。
    used: Mutex<[u32; BUFFERS]>,
}

impl SampleBank {
    pub(crate) const fn new() -> Self {
        Self {
            buffers: [const {
                Buffer {
                    samples: OnceLock::new(),
                    id: AtomicU32::new(0),
                    generation: AtomicU32::new(0),
                    length: AtomicU32::new(0),
                    rate: AtomicU32::new(0),
                }
            }; BUFFERS],
            used: Mutex::new([0; BUFFERS]),
        }
    }

    /// 音を置く。いっぱいなら、最も長く使っていない音と入れ替える。同じ名前の音があれば書き換える。
    pub fn load(&self, name: &str, samples: &[f32], rate: u32) {
        let id = sample_id(name);
        if id == 0 || samples.is_empty() || rate == 0 {
            return;
        }
        let mut used = self.used.lock().unwrap_or_else(|e| e.into_inner());
        let index = self
            .find(id)
            .or_else(|| (0..BUFFERS).min_by_key(|i| used[*i]))
            .unwrap_or(0);
        let buffer = &self.buffers[index];
        buffer.id.store(0, Ordering::Release);
        buffer.generation.fetch_add(1, Ordering::AcqRel);
        let cells = buffer
            .samples
            .get_or_init(|| (0..MAX_SAMPLE_FRAMES).map(|_| AtomicF32::zero()).collect());
        for (cell, sample) in cells.iter().zip(samples) {
            cell.store(if sample.is_finite() { *sample } else { 0.0 });
        }
        let length = samples.len().min(MAX_SAMPLE_FRAMES) as u32;
        buffer.length.store(length, Ordering::Relaxed);
        buffer.rate.store(rate, Ordering::Relaxed);
        buffer.id.store(id, Ordering::Release);
        used[index] = Self::next_turn(&used);
    }

    /// もう置いてあるか。あれば、使ったことにして残りやすくする。
    pub fn keep(&self, name: &str) -> bool {
        let mut used = self.used.lock().unwrap_or_else(|e| e.into_inner());
        let found = self.find(sample_id(name));
        if let Some(index) = found {
            used[index] = Self::next_turn(&used);
        }
        found.is_some()
    }

    fn next_turn(used: &[u32; BUFFERS]) -> u32 {
        used.iter().max().map_or(1, |last| last + 1)
    }

    fn find(&self, id: u32) -> Option<usize> {
        self.buffers
            .iter()
            .position(|b| id != 0 && b.id.load(Ordering::Acquire) == id)
    }
}

/// 鳴っている 1 音。
#[derive(Clone, Copy, Default)]
struct Voice {
    is_on: bool,
    buffer: usize,
    generation: u32,
    position: f64,
    /// 1 フレームに進む量。逆再生なら負。
    step: f64,
    start: f64,
    end: f64,
    gain: f32,
    attack: f32,
    attack_step: f32,
    /// 終わりの何フレーム前から弱めるかの逆数。
    end_step: f32,
    decay: f32,
    is_flowing: bool,
    /// 1 から 0 へ下げて消す。`is_leaving` の間だけ動く。
    release: f32,
    is_leaving: bool,
}

impl Voice {
    /// 終わりまでのフレーム数。
    fn frames_left(&self) -> f64 {
        let left = if self.step > 0.0 {
            self.end - self.position
        } else {
            self.position - self.start
        };
        left / self.step.abs()
    }

    fn next(&mut self, cells: &[AtomicF32], release: f32) -> f32 {
        let left = self.frames_left();
        if left <= 0.0 || self.release <= 0.0 {
            self.is_on = false;
            return 0.0;
        }
        let edge = (left as f32 * self.end_step).min(1.0);
        self.attack = (self.attack + self.attack_step).min(1.0);
        let mut shape = self.attack * edge;
        if self.is_flowing {
            // 重ねている間も、合わせた大きさが変わらないようにする。
            shape = shape.sqrt();
        }
        if self.is_leaving {
            self.release -= release;
        }
        let sample = read(cells, self.position);
        self.position += self.step;
        self.gain *= self.decay;
        sample * self.gain * shape * self.release.max(0.0)
    }
}

/// 4 点から滑らかに補間する。高さを変えてもざらつかない。
fn read(cells: &[AtomicF32], position: f64) -> f32 {
    let index = position as usize;
    let t = (position - index as f64) as f32;
    let at = |i: usize| cells.get(i).map_or(0.0, AtomicF32::load);
    let (a, b, c, d) = (
        at(index.saturating_sub(1)),
        at(index),
        at(index + 1),
        at(index + 2),
    );
    let slope = (c - a) * 0.5;
    let curve = a - 2.5 * b + 2.0 * c - 0.5 * d;
    let bend = (d - a) * 0.5 + (b - c) * 1.5;
    ((bend * t + curve) * t + slope) * t + b
}

#[derive(Default)]
struct Player {
    voices: [Voice; VOICES],
    filter: Filter,
    /// 0 になるまで、フィルターの余韻を出す。
    tail: u32,
}

/// 流す音の、終わりと次の頭を重ねるフレーム数。
fn overlap_frames(frames: f64, sample_rate: f32) -> f64 {
    (frames * MOST_OVERLAP)
        .min(f64::from(OVERLAP_SECONDS * sample_rate))
        .max(1.0)
}

/// パッチの 2 つの音を鳴らす。
pub(crate) struct Sampler {
    players: [Player; SAMPLES],
    release_step: f32,
    sample_rate: f32,
}

impl Sampler {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            players: Default::default(),
            release_step: 1.0 / (RELEASE_SECONDS * sample_rate),
            sample_rate,
        }
    }

    /// `semitones` だけ高さを変えて鳴らし、鳴る長さ(秒)を返す。置き場にまだない音なら、何もしない。
    pub fn play(
        &mut self,
        index: usize,
        velocity: f32,
        semitones: f32,
        slot: &SampleSlot,
        bank: &SampleBank,
    ) -> Option<f32> {
        let buffer = bank.find(slot.id)?;
        let source = &bank.buffers[buffer];
        let length = f64::from(source.length.load(Ordering::Relaxed));
        let rate = f64::from(source.rate.load(Ordering::Relaxed));
        let sound = &slot.sound;
        let start = length * f64::from(sound.start.min(sound.end));
        let end = length * f64::from(sound.start.max(sound.end));
        let speed = rate / f64::from(self.sample_rate) * f64::from(semitones / 12.0).exp2();
        let is_reversed = sound.reverse >= 0.5;

        let is_flowing = slot.mode == SampleSlot::FLOW;
        let frames = (end - start) / speed;
        let player = &mut self.players[index];
        for voice in &mut player.voices {
            // 流している時は、前の音の終わりに重ねる。
            voice.is_leaving |= !(is_flowing && voice.is_flowing);
        }
        // 空いている方、なければ、先に消え始めた(小さい)方を使う。
        let quietest = |v: &&mut Voice| {
            if v.is_on {
                (v.release * 1e4) as i32
            } else {
                -1
            }
        };
        let voice = player.voices.iter_mut().min_by_key(quietest)?;
        let is_full = is_flowing || sound.decay >= FULL_DECAY_SECONDS;
        let (attack_step, end_step) = if is_flowing {
            let step = 1.0 / overlap_frames(frames, self.sample_rate) as f32;
            (step, step)
        } else {
            let step = |seconds: f32| 1.0 / (seconds * self.sample_rate);
            (step(ATTACK_SECONDS), step(END_FADE_SECONDS))
        };
        *voice = Voice {
            is_on: end > start,
            buffer,
            generation: source.generation.load(Ordering::Acquire),
            position: if is_reversed { end } else { start },
            step: if is_reversed { -speed } else { speed },
            start,
            end,
            gain: velocity,
            attack: 0.0,
            attack_step,
            end_step,
            is_flowing,
            decay: if is_full {
                1.0
            } else {
                // 余韻の長さで、40 dB 小さくなる。
                decay_factor(sound.decay / 4.6, self.sample_rate)
            },
            release: 1.0,
            is_leaving: false,
        };
        player.tail = (TAIL_SECONDS * self.sample_rate) as u32;
        let seconds = frames as f32 / self.sample_rate;
        Some(if is_full {
            seconds
        } else {
            seconds.min(sound.decay)
        })
    }

    /// 流す音を続ける。[`CONTROL_FRAMES`] ごとに呼ぶ。
    pub fn flow(&mut self, slots: &[SampleSlot; SAMPLES], bank: &SampleBank) {
        for (index, slot) in slots.iter().enumerate() {
            let is_wanted = slot.mode == SampleSlot::FLOW && slot.id != 0;
            let mut continues = false;
            for voice in self.players[index].voices.iter_mut() {
                if !voice.is_on || !voice.is_flowing {
                    continue;
                }
                let id = bank.buffers[voice.buffer].id.load(Ordering::Acquire);
                voice.is_leaving |= !is_wanted || id != slot.id;
                let overlap = 1.0 / f64::from(voice.end_step);
                continues |= !voice.is_leaving && voice.frames_left() > overlap;
            }
            if is_wanted && !continues {
                self.play(index, 1.0, slot.sound.pitch, slot, bank);
            }
        }
    }

    /// 鳴っている音を、短く消す。
    pub fn release(&mut self) {
        for voice in self.players.iter_mut().flat_map(|p| &mut p.voices) {
            voice.is_leaving = true;
        }
    }

    /// すぐに止める。何も聞こえていない時に使う。
    pub fn silence(&mut self) {
        self.players = Default::default();
    }

    pub fn is_sounding(&self) -> bool {
        self.players.iter().any(|p| p.tail > 0)
    }

    /// [`CONTROL_FRAMES`] ごとに呼ぶ。
    pub fn control(&mut self, cutoffs: [f32; SAMPLES], bank: &SampleBank) {
        for (player, cutoff) in self.players.iter_mut().zip(cutoffs) {
            if player.tail == 0 {
                continue;
            }
            player.filter.set_cutoff(cutoff, self.sample_rate);
            for voice in player.voices.iter_mut().filter(|v| v.is_on) {
                let generation = bank.buffers[voice.buffer]
                    .generation
                    .load(Ordering::Acquire);
                voice.is_on = generation == voice.generation;
            }
            if player.voices.iter().any(|v| v.is_on) {
                player.tail = (TAIL_SECONDS * self.sample_rate) as u32;
            } else {
                player.tail = player.tail.saturating_sub(CONTROL_FRAMES as u32);
                if player.tail == 0 {
                    player.filter = Filter::default();
                }
            }
        }
    }

    pub fn next_samples(&mut self, bank: &SampleBank) -> [f32; SAMPLES] {
        let release = self.release_step;
        self.players.each_mut().map(|player| {
            if player.tail == 0 {
                return 0.0;
            }
            let mut sum = 0.0;
            for voice in player.voices.iter_mut().filter(|v| v.is_on) {
                if let Some(cells) = bank.buffers[voice.buffer].samples.get() {
                    sum += voice.next(cells, release);
                }
            }
            player.filter.process(sum, DAMPING).low
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_least_recently_used_sound_is_replaced() {
        let bank = SampleBank::new();
        for i in 0..BUFFERS {
            bank.load(&format!("s{i}"), &[0.5; 10], 48_000);
        }
        assert!(bank.keep("s0"));
        bank.load("new", &[0.5; 10], 48_000);
        assert!(bank.keep("s0") && bank.keep("new"));
        assert!(!bank.keep("s1"));
    }

    #[test]
    fn a_long_sound_is_cut_and_broken_values_become_silence() {
        let bank = SampleBank::new();
        bank.load("long", &vec![f32::NAN; MAX_SAMPLE_FRAMES + 5], 48_000);
        let buffer = &bank.buffers[bank.find(sample_id("long")).unwrap()];
        assert_eq!(
            buffer.length.load(Ordering::Relaxed) as usize,
            MAX_SAMPLE_FRAMES
        );
        assert_eq!(read(buffer.samples.get().unwrap(), 3.5), 0.0);
        bank.load("", &[1.0], 48_000);
        bank.load("empty", &[], 48_000);
        assert!(!bank.keep("") && !bank.keep("empty"));
    }
}

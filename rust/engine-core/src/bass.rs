use crate::dsp::{decay_factor, Filter, Oscillator, CONTROL_FRAMES, SILENCE};
use crate::patch::BassSound;
use bytemuck::Zeroable;
use std::f32::consts::TAU;

/// 音色が変わった時に、段差を出さずに移る速さ(1 フレームごとの割合)。
const GLIDE: f32 = 0.01;
/// うねりが一番閉じた時に、暗くなるオクターブ数。
const WOBBLE_OCTAVES: f32 = 3.5;
/// 歪みを最大にした時の、入力の大きさ。
const MOST_DRIVE: f32 = 9.0;
const LOWEST_CUTOFF_HZ: f32 = 30.0;

/// 単音のベース。2 つの発振器とサイン波、ローパスフィルター、歪み。
pub struct Bass {
    sample_rate: f32,
    oscillators: [Oscillator; 2],
    sub_phase: f32,
    filter: Filter,
    sound: BassSound,
    /// 今の高さと、向かっている高さ(MIDI ノート番号)。
    note: f32,
    target_note: f32,
    glide: f32,
    frequency: f32,
    velocity: f32,
    target_velocity: f32,
    soft: f32,
    sub: f32,
    drive: f32,
    is_held: bool,
    is_attacking: bool,
    level: f32,
    attack_step: f32,
    decay: f32,
    release: f32,
}

impl Bass {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            oscillators: [Oscillator::default(), Oscillator::with_phase(0.37)],
            sub_phase: 0.0,
            filter: Filter::default(),
            sound: BassSound::zeroed(),
            note: 0.0,
            target_note: 0.0,
            glide: 1.0,
            frequency: 0.0,
            velocity: 0.0,
            target_velocity: 0.0,
            soft: 0.0,
            sub: 0.0,
            drive: 0.0,
            is_held: false,
            is_attacking: false,
            level: 0.0,
            attack_step: 0.0,
            decay: 0.0,
            release: 0.0,
        }
    }

    /// `slides` なら、鳴っている音を切らずに、高さだけを滑らせる。
    pub fn note_on(&mut self, note: i32, velocity: f32, slides: bool, sound: &BassSound) {
        self.target_note = note as f32;
        let is_silent = self.level == 0.0;
        if is_silent {
            self.velocity = velocity;
            self.soft = sound.soft;
            self.sub = sound.sub;
            self.drive = sound.drive;
            self.sub_phase = 0.0;
        }
        self.target_velocity = velocity;
        self.follow(sound);
        if slides && !is_silent {
            self.is_held = true;
            return;
        }
        self.note = self.target_note;
        self.is_held = true;
        self.is_attacking = true;
    }

    pub fn note_off(&mut self) {
        self.is_held = false;
        self.is_attacking = false;
    }

    /// 鳴っている音の音色を変える。
    pub fn follow(&mut self, sound: &BassSound) {
        self.sound = *sound;
        self.attack_step = 1.0 / (sound.attack * self.sample_rate);
        self.decay = 1.0 - decay_factor(sound.decay, self.sample_rate);
        self.release = decay_factor(sound.release, self.sample_rate);
        // 決めた時間で、残りが 5% になる。
        let frames = sound.glide * self.sample_rate / CONTROL_FRAMES as f32;
        self.glide = 1.0 - (-3.0 / frames.max(1.0)).exp();
    }

    /// `brightness` は明るさをずらすオクターブ数、`wobble` はうねりの深さ、`steps` は曲の中での位置。
    pub fn control(&mut self, brightness: f32, wobble: f32, steps: f64) {
        self.note += (self.target_note - self.note) * self.glide;
        self.frequency = 440.0 * ((self.note - 69.0) / 12.0).exp2();
        for (oscillator, side) in self.oscillators.iter_mut().zip([-0.5, 0.5]) {
            let detuned = self.frequency * (side * self.sound.detune / 12.0).exp2();
            oscillator.set_frequency(detuned, self.sample_rate);
        }
        // 拍の頭で一番開く。
        let turn = (steps / f64::from(self.sound.wobble_steps.max(0.5))).fract() as f32;
        let closed = 0.5 - 0.5 * (turn * TAU).cos();
        let octaves = brightness - closed * wobble.clamp(0.0, 1.0) * WOBBLE_OCTAVES;
        let cutoff =
            (self.sound.cutoff + self.sound.sweep * self.level * self.level) * octaves.exp2();
        self.filter
            .set_cutoff(cutoff.max(LOWEST_CUTOFF_HZ), self.sample_rate);
    }

    pub fn next_sample(&mut self) -> f32 {
        if !self.is_held && self.level == 0.0 {
            return 0.0;
        }
        self.advance_envelope();
        self.velocity += (self.target_velocity - self.velocity) * GLIDE;
        self.soft += (self.sound.soft - self.soft) * GLIDE;
        self.sub += (self.sound.sub - self.sub) * GLIDE;
        self.drive += (self.sound.drive - self.drive) * GLIDE;

        let soft = self.soft;
        let wave = self
            .oscillators
            .iter_mut()
            .map(|o| o.next(soft))
            .sum::<f32>()
            * 0.5;
        let tone = self.filter.process(wave, self.sound.damping).low;
        self.sub_phase = (self.sub_phase + self.frequency / self.sample_rate).fract();
        // サイン波を多くするほど、発振器は下げる。最大で、ほぼサイン波だけになる。
        let sub = (self.sub_phase * TAU).sin() * self.sub;
        let mix = tone * (1.0 - 0.8 * self.sub) + sub;
        let gain = 1.0 + (MOST_DRIVE - 1.0) * self.drive * self.drive;
        // 歪ませても、音量は大きく変えない。
        let driven = (mix * gain).tanh() / gain.sqrt().max(1.0) * 1.3;
        let shaped = mix + (driven - mix) * (self.drive * 4.0).min(1.0);
        shaped * self.level * self.velocity
    }

    fn advance_envelope(&mut self) {
        if self.is_attacking {
            self.level += self.attack_step;
            if self.level >= 1.0 {
                self.level = 1.0;
                self.is_attacking = false;
            }
        } else if self.is_held {
            self.level += (self.sound.sustain - self.level) * self.decay;
        } else {
            self.level *= self.release;
        }
        if !self.is_attacking && self.level < SILENCE {
            self.level = 0.0;
        }
    }
}

use crate::dsp::{decay_factor, poly_blep, Filter, Random, SILENCE};
use crate::patch::{DrumSound, DRUMS};
use std::f32::consts::TAU;

const ATTACK_SECONDS: f32 = 0.0008;
const KICK_SWEEP_SECONDS: f32 = 0.028;
const KICK_DRIVE: f32 = 1.8;
const SNARE_TONE_HZ: f32 = 185.0;
const SNARE_NOISE_HZ: f32 = 1900.0;
const HAT_HZ: f32 = 7500.0;
const SNARE_RING_HZ: f32 = 336.0;
/// 互いに割り切れない高さの矩形波。古いリズムマシンの、金属の音の作り方。
const METAL_HZ: [f32; 6] = [205.3, 304.4, 369.6, 522.7, 540.0, 800.0];
const OPEN_HAT_HZ: f32 = 6200.0;
const CLAP_HZ: f32 = 1150.0;
/// 手拍子がばらけて聞こえるように、短い音を続けて鳴らす間隔と回数。
const CLAP_GAP_SECONDS: f32 = 0.011;
const CLAP_CLAPS: u32 = 3;
const CLAP_CLAP_SECONDS: f32 = 0.004;
/// カウベルの 2 つの矩形波の比(540 Hz と 800 Hz)。少しでも変えると、カウベルに聞こえない。
const COWBELL_RATIOS: [f32; 2] = [0.675, 1.0];
/// 高い方の音のすぐ上だけを鋭く通すと、丸い音になる。
const COWBELL_BAND: f32 = 1.09;
const COWBELL_DAMPING: f32 = 0.24;
/// 打った瞬間の強い音と、その後に残る余韻の大きさ。
const COWBELL_STRIKE_SECONDS: f32 = 0.014;
const COWBELL_TAIL: f32 = 0.4;

/// 短い立ち上がりの後、減衰する音量。
#[derive(Clone, Copy, Default)]
struct Envelope {
    level: f32,
    peak: f32,
    attacking: bool,
    decay_factor: f32,
}

impl Envelope {
    fn trigger(&mut self, peak: f32, decay_factor: f32) {
        self.peak = peak.max(self.level);
        self.attacking = true;
        self.decay_factor = decay_factor;
    }

    fn next(&mut self, attack_step: f32) -> f32 {
        if self.attacking {
            self.level += attack_step;
            if self.level >= self.peak {
                self.level = self.peak;
                self.attacking = false;
            }
        } else {
            self.level *= self.decay_factor;
            if self.level < SILENCE {
                self.level = 0.0;
            }
        }
        self.level
    }
}

/// 打楽器を合成する。並びは、パッチの `drums` と同じ。
pub struct Percussion {
    sample_rate: f32,
    envelopes: [Envelope; DRUMS],
    attack_step: f32,
    kick_phase: f32,
    kick_sweep: f32,
    kick_sweep_factor: f32,
    snare_phase: f32,
    snare_filter: Filter,
    hat_filter: Filter,
    output_filter: Filter,
    noise: Random,
    kick_tone: f32,
    snare_ring: f32,
    ring_phase: f32,
    hat_metal: f32,
    metal_phases: [f32; 6],
    kick_sweep_hz: f32,
    clap_filter: Filter,
    /// 残りの短い音の数と、次までのフレーム数。
    claps_left: u32,
    clap_countdown: u32,
    clap_burst: f32,
    clap_burst_factor: f32,
    open_hat_filter: Filter,
    cowbell_phases: [f32; 2],
    cowbell_filter: Filter,
    cowbell_tone: f32,
    cowbell_strike: f32,
    cowbell_strike_factor: f32,
}

impl Percussion {
    pub const KICK: usize = 0;
    const HAT: usize = 2;
    const CLAP: usize = 3;
    const OPEN_HAT: usize = 4;
    const COWBELL: usize = 5;

    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            envelopes: [Envelope::default(); DRUMS],
            attack_step: 1.0 / (ATTACK_SECONDS * sample_rate),
            kick_phase: 0.0,
            kick_sweep: 0.0,
            kick_sweep_factor: decay_factor(KICK_SWEEP_SECONDS, sample_rate),
            snare_phase: 0.0,
            snare_filter: Filter::default(),
            hat_filter: Filter::default(),
            output_filter: Filter::default(),
            noise: Random::new(0x2F6E_2B1D),
            kick_tone: 0.0,
            snare_ring: 0.0,
            ring_phase: 0.0,
            hat_metal: 0.0,
            metal_phases: [0.0, 0.17, 0.39, 0.53, 0.71, 0.88],
            kick_sweep_hz: 0.0,
            clap_filter: Filter::default(),
            claps_left: 0,
            clap_countdown: 0,
            clap_burst: 0.0,
            clap_burst_factor: decay_factor(CLAP_CLAP_SECONDS, sample_rate),
            open_hat_filter: Filter::default(),
            cowbell_phases: [0.0; 2],
            cowbell_filter: Filter::default(),
            cowbell_tone: 800.0,
            cowbell_strike: 0.0,
            cowbell_strike_factor: decay_factor(COWBELL_STRIKE_SECONDS, sample_rate),
        }
    }

    pub fn hit(&mut self, drum: usize, velocity: f32, sound: &DrumSound) {
        let (level, decay) = [
            (sound.kick, sound.kick_decay),
            (sound.snare, sound.snare_decay),
            (sound.hat, sound.hat_decay),
            (sound.clap, sound.clap_decay),
            (sound.open_hat, sound.open_hat_decay),
            (sound.cowbell, sound.cowbell_decay),
        ][drum];
        self.snare_ring = sound.snare_ring;
        self.hat_metal = sound.hat_metal;
        let envelope = &mut self.envelopes[drum];
        if drum == Self::KICK {
            // 前の音が残っていない時だけ、波形を頭からそろえる。
            if envelope.level < 0.001 {
                self.kick_phase = 0.0;
            }
            self.kick_sweep = 1.0;
            self.kick_tone = sound.kick_tone;
            self.kick_sweep_hz = sound.kick_sweep;
        }
        if drum == Self::COWBELL {
            self.cowbell_strike = 1.0;
            self.cowbell_tone = sound.cowbell_tone;
        }
        if drum == Self::CLAP {
            self.claps_left = CLAP_CLAPS;
            self.clap_countdown = 0;
        }
        envelope.trigger(velocity * level, decay_factor(decay, self.sample_rate));
        if drum == Self::HAT {
            // 本物のハイハットと同じで、閉じると開いた音が止まる。
            self.envelopes[Self::OPEN_HAT].decay_factor = decay_factor(0.006, self.sample_rate);
        }
    }

    pub fn control(&mut self, cutoff: f32) {
        self.snare_filter
            .set_cutoff(SNARE_NOISE_HZ, self.sample_rate);
        self.hat_filter.set_cutoff(HAT_HZ, self.sample_rate);
        self.clap_filter.set_cutoff(CLAP_HZ, self.sample_rate);
        self.open_hat_filter
            .set_cutoff(OPEN_HAT_HZ, self.sample_rate);
        self.cowbell_filter
            .set_cutoff(self.cowbell_tone * COWBELL_BAND, self.sample_rate);
        self.output_filter.set_cutoff(cutoff, self.sample_rate);
    }

    pub fn next_sample(&mut self) -> f32 {
        let noise = self.noise.next() * 2.0 - 1.0;
        let [kick_level, snare_level, hat_level] =
            [0, 1, 2].map(|i| self.envelopes[i].next(self.attack_step));

        let kick_hz = self.kick_tone + self.kick_sweep_hz * self.kick_sweep;
        self.kick_sweep *= self.kick_sweep_factor;
        self.kick_phase = (self.kick_phase + kick_hz / self.sample_rate).fract();
        let kick = ((self.kick_phase * TAU).sin() * kick_level * KICK_DRIVE).tanh();

        self.snare_phase = (self.snare_phase + SNARE_TONE_HZ / self.sample_rate).fract();
        let mut body = (self.snare_phase * TAU).sin() * snare_level;
        if self.snare_ring > 0.0 && snare_level > 0.0 {
            self.ring_phase = (self.ring_phase + SNARE_RING_HZ / self.sample_rate).fract();
            // 高い方の胴鳴りは、先に消える。
            body += (self.ring_phase * TAU).sin() * snare_level * snare_level * self.snare_ring;
        }
        let snare = self.snare_filter.process(noise, 1.0).band * 1.2 + body * 0.5;

        let metal = if self.hat_metal > 0.0 {
            noise + (self.next_metal() - noise) * self.hat_metal
        } else {
            noise
        };
        let hat = self.hat_filter.process(metal, 0.8).high;

        let mix = kick + snare * snare_level + hat * hat_level + self.next_extra(noise, metal);
        self.output_filter.process(mix, 1.4).low
    }

    fn next_metal(&mut self) -> f32 {
        let mut sum = 0.0;
        for (phase, hz) in self.metal_phases.iter_mut().zip(METAL_HZ) {
            *phase = (*phase + hz / self.sample_rate).fract();
            sum += if *phase < 0.5 { 0.6 } else { -0.6 };
        }
        sum
    }

    /// クラップ、オープンハット、カウベル。鳴っていない間は計算しない。
    fn next_extra(&mut self, noise: f32, metal: f32) -> f32 {
        let [clap_level, open_level, bell_level] =
            [3, 4, 5].map(|i| self.envelopes[i].next(self.attack_step));
        let mut mix = 0.0;
        if clap_level > 0.0 {
            if self.claps_left > 0 {
                if self.clap_countdown == 0 {
                    self.claps_left -= 1;
                    self.clap_countdown = (CLAP_GAP_SECONDS * self.sample_rate) as u32;
                    self.clap_burst = 1.0;
                }
                self.clap_countdown -= 1;
            }
            self.clap_burst *= self.clap_burst_factor;
            let tail = if self.claps_left == 0 { 0.5 } else { 0.0 };
            let clap = self.clap_filter.process(noise, 0.7).band;
            mix += clap * clap_level * (self.clap_burst + tail) * 1.6;
        }
        if open_level > 0.0 {
            mix += self.open_hat_filter.process(metal, 0.6).high * open_level * 0.8;
        }
        if bell_level > 0.0 {
            let mut square = 0.0;
            for (phase, ratio) in self.cowbell_phases.iter_mut().zip(COWBELL_RATIOS) {
                let step = self.cowbell_tone * ratio / self.sample_rate;
                *phase = (*phase + step).fract();
                let edges = poly_blep(*phase, step) - poly_blep((*phase + 0.5).fract(), step);
                square += if *phase < 0.5 { 1.0 } else { -1.0 } + edges;
            }
            self.cowbell_strike *= self.cowbell_strike_factor;
            let shape = COWBELL_TAIL + (1.0 - COWBELL_TAIL) * self.cowbell_strike;
            let bell = self.cowbell_filter.process(square * shape, COWBELL_DAMPING);
            mix += bell.band * COWBELL_DAMPING * bell_level;
        }
        mix
    }
}

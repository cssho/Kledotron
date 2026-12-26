use crate::dsp::{decay_factor, Filter, Random, SILENCE};
use crate::patch::{DrumSound, DRUMS};
use std::f32::consts::TAU;

const ATTACK_SECONDS: f32 = 0.0008;
const KICK_LOW_HZ: f32 = 50.0;
/// 端末のスピーカーでも聞こえるように、出だしは中音域から下げる。
const KICK_SWEEP_HZ: f32 = 260.0;
const KICK_SWEEP_SECONDS: f32 = 0.028;
const KICK_DRIVE: f32 = 1.8;
const SNARE_TONE_HZ: f32 = 185.0;
const SNARE_NOISE_HZ: f32 = 1900.0;
const HAT_HZ: f32 = 7500.0;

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

/// キック、スネア、ハイハットを合成する。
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
}

impl Percussion {
    pub const KICK: usize = 0;
    pub const HAT: usize = 2;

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
        }
    }

    pub fn hit(&mut self, drum: usize, velocity: f32, sound: &DrumSound) {
        let (level, decay) = [
            (sound.kick, sound.kick_decay),
            (sound.snare, sound.snare_decay),
            (sound.hat, sound.hat_decay),
        ][drum];
        let envelope = &mut self.envelopes[drum];
        if drum == Self::KICK {
            // 前の音が残っていない時だけ、波形を頭からそろえる。
            if envelope.level < 0.001 {
                self.kick_phase = 0.0;
            }
            self.kick_sweep = 1.0;
        }
        envelope.trigger(velocity * level, decay_factor(decay, self.sample_rate));
    }

    pub fn control(&mut self, cutoff: f32) {
        self.snare_filter
            .set_cutoff(SNARE_NOISE_HZ, self.sample_rate);
        self.hat_filter.set_cutoff(HAT_HZ, self.sample_rate);
        self.output_filter.set_cutoff(cutoff, self.sample_rate);
    }

    pub fn next_sample(&mut self) -> f32 {
        let noise = self.noise.next() * 2.0 - 1.0;
        let [kick_level, snare_level, hat_level] =
            [0, 1, 2].map(|i| self.envelopes[i].next(self.attack_step));

        let kick_hz = KICK_LOW_HZ + KICK_SWEEP_HZ * self.kick_sweep;
        self.kick_sweep *= self.kick_sweep_factor;
        self.kick_phase = (self.kick_phase + kick_hz / self.sample_rate).fract();
        let kick = ((self.kick_phase * TAU).sin() * kick_level * KICK_DRIVE).tanh();

        self.snare_phase = (self.snare_phase + SNARE_TONE_HZ / self.sample_rate).fract();
        let body = (self.snare_phase * TAU).sin() * snare_level;
        let snare = self.snare_filter.process(noise, 1.0).band * 1.2 + body * 0.5;

        let hat = self.hat_filter.process(noise, 0.8).high;

        let mix = kick + snare * snare_level + hat * hat_level;
        self.output_filter.process(mix, 1.4).low
    }
}

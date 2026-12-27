use crate::dsp::{decay_factor, Filter, Oscillator, CONTROL_FRAMES, SILENCE};
use crate::patch::ArpSound;
use crate::string::PluckedString;
use bytemuck::Zeroable;

/// 強さや音色が変わった時に、段差を出さずに移る速さ(1 フレームごとの割合)。
const GLIDE: f32 = 0.01;
/// 弦の余韻の長さ。音全体の減衰に対する割合。
const STRING_LENGTH: f32 = 2.0;

/// 単音のボイス。発振器とはじいた弦、ローパスフィルター、減衰エンベロープ。
pub struct Voice {
    sample_rate: f32,
    oscillator: Oscillator,
    sub: Oscillator,
    string: PluckedString,
    filter: Filter,
    sound: ArpSound,
    velocity: f32,
    target_velocity: f32,
    soft: f32,
    sub_level: f32,
    attacking: bool,
    level: f32,
    attack_step: f32,
    decay_factor: f32,
}

impl Voice {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            oscillator: Oscillator::default(),
            sub: Oscillator::default(),
            string: PluckedString::new(sample_rate),
            filter: Filter::default(),
            sound: ArpSound::zeroed(),
            velocity: 0.0,
            target_velocity: 0.0,
            soft: 0.0,
            sub_level: 0.0,
            attacking: false,
            level: 0.0,
            attack_step: 0.0,
            decay_factor: 0.0,
        }
    }

    /// 前の音が残っていても、位相と音量を引き継ぐのでクリック音が出ない。
    pub fn note_on(&mut self, frequency: f32, velocity: f32, sound: &ArpSound) {
        self.oscillator.set_frequency(frequency, self.sample_rate);
        self.sub.set_frequency(frequency / 2.0, self.sample_rate);
        if self.level == 0.0 {
            self.velocity = velocity;
            self.soft = sound.soft;
            self.sub_level = sound.sub;
        }
        self.target_velocity = velocity;
        self.sound = *sound;
        if sound.pluck > 0.0 {
            self.string.pluck(frequency, sound.decay * STRING_LENGTH);
        }
        self.attacking = true;
        self.attack_step = 1.0 / (sound.attack * self.sample_rate);
        self.decay_factor = decay_factor(sound.decay, self.sample_rate);
    }

    /// 鳴っている音の音色を変える。立ち上がりと長さは、次の音から変わる。
    pub fn follow(&mut self, sound: &ArpSound) {
        self.sound = *sound;
    }

    /// `brightness` は、フィルターの明るさをずらすオクターブ数。
    pub fn control(&mut self, brightness: f32) {
        // 次の区間の終わりの音量に合わせて、明るさを動かす。
        let level = if self.attacking {
            (self.level + self.attack_step * CONTROL_FRAMES as f32).min(1.0)
        } else {
            self.level
        };
        let cutoff = (self.sound.cutoff + self.sound.sweep * level * level) * brightness.exp2();
        self.filter.set_cutoff(cutoff, self.sample_rate);
    }

    pub fn next_sample(&mut self) -> f32 {
        if !self.attacking && self.level == 0.0 {
            return 0.0;
        }
        self.advance_envelope();
        self.velocity += (self.target_velocity - self.velocity) * GLIDE;
        self.soft += (self.sound.soft - self.soft) * GLIDE;
        self.sub_level += (self.sound.sub - self.sub_level) * GLIDE;
        let source = self.oscillator.next(self.soft) + self.sub.next(1.0) * self.sub_level;
        let source = if self.sound.pluck > 0.0 {
            source + (self.string.next_sample() - source) * self.sound.pluck
        } else {
            source
        };
        self.filter.process(source, self.sound.damping).low * self.level * self.velocity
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
}

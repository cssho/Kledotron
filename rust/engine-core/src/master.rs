//! 曲全体にかけるエフェクト。量が 0 のものは計算を飛ばし、音に触れない。

use crate::dsp::{decay_factor, flush, silent_buffer, CONTROL_FRAMES};
use crate::patch::Effects;
use std::f32::consts::TAU;

const SMOOTHING_SECONDS: f32 = 0.015;
/// 刻みの角を丸める時間。短すぎると、開け閉めのたびにプチッと鳴る。
const GATE_SECONDS: f32 = 0.003;

const DRIVE_GAIN: f32 = 11.0;

/// 音の標本を取り直す間隔の、最も長い時の値(秒)。
const CRUSH_SECONDS: f32 = 0.000_25;
/// 音の大きさの段の、最も粗い時の幅。
const CRUSH_STEP: f32 = 0.06;

const CHORUS_SECONDS: f32 = 0.014;
const CHORUS_DEPTH_SECONDS: f32 = 0.004;
/// 揺れ 1 回の長さ(16 分音符の数)。
const CHORUS_STEPS: f64 = 16.0;

const PHASER_LOW_HZ: f32 = 220.0;
/// うねりの幅(オクターブ)。
const PHASER_OCTAVES: f32 = 4.0;
const PHASER_FEEDBACK: f32 = 0.45;

/// 曲の中での位置。単位は 16 分音符。
#[derive(Clone, Copy)]
pub struct Place {
    pub position: f64,
    /// ひと回りの長さ。
    pub lap: f64,
}

impl Place {
    /// 周期が `steps` のうねりの、今の位置(0〜1)。
    ///
    /// くり返す録音がつながるように、ひと回りでちょうど割り切れる周期に直す。
    fn turn(self, steps: f64) -> f32 {
        let turns = (self.lap / steps).round().max(1.0);
        (self.position / self.lap * turns).fract() as f32
    }
}

/// 目標へ滑らかに近づき、[`CONTROL_FRAMES`] の間を直線でつなぐ値。
#[derive(Clone, Copy, Default)]
struct Ramp {
    value: f32,
    step: f32,
}

impl Ramp {
    fn retarget(&mut self, target: f32, rate: f32) {
        let distance = target - self.value;
        if distance.abs() < 1.0e-4 {
            *self = Self {
                value: target,
                step: 0.0,
            };
        } else {
            self.step = distance * rate / CONTROL_FRAMES as f32;
        }
    }

    fn next(&mut self) -> f32 {
        self.value += self.step;
        self.value
    }

    fn is_zero(self) -> bool {
        self.value == 0.0 && self.step == 0.0
    }
}

pub struct Master {
    sample_rate: f32,
    rate: f32,
    drive: Ramp,
    crush: Crush,
    phaser: Phaser,
    chorus: Chorus,
    gate: Gate,
}

impl Master {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            rate: 1.0 - decay_factor(SMOOTHING_SECONDS, sample_rate).powi(CONTROL_FRAMES as i32),
            drive: Ramp::default(),
            crush: Crush::default(),
            phaser: Phaser::default(),
            chorus: Chorus::new(sample_rate),
            gate: Gate::new(sample_rate),
        }
    }

    /// [`CONTROL_FRAMES`] ごとに呼ぶ。
    pub fn control(&mut self, effects: &Effects, place: Place) {
        let rate = self.rate;
        self.drive.retarget(effects.drive, rate);
        self.crush.amount.retarget(effects.crush, rate);
        self.crush.longest = CRUSH_SECONDS * self.sample_rate;

        self.phaser.amount.retarget(effects.phaser, rate);
        if self.phaser.amount.is_zero() {
            self.phaser.stages = Default::default();
            self.phaser.last = [0.0; 2];
        } else {
            let turn = place.turn(f64::from(effects.phaser_steps));
            for (side, sweep) in self.phaser.sweeps.iter_mut().enumerate() {
                // 左右をずらして、うねりに広がりを付ける。
                let wave = 0.5 - 0.5 * (TAU * (turn + side as f32 * 0.12)).cos();
                let hertz = PHASER_LOW_HZ * (PHASER_OCTAVES * wave).exp2();
                let tangent = (0.5 * TAU * hertz / self.sample_rate).tan();
                sweep.retarget((tangent - 1.0) / (tangent + 1.0), rate);
            }
        }

        self.chorus.amount.retarget(effects.chorus, rate);
        if self.chorus.amount.is_zero() {
            self.chorus.clear();
        } else {
            let turn = place.turn(CHORUS_STEPS);
            for (side, delay) in self.chorus.delays.iter_mut().enumerate() {
                let wave = (TAU * (turn + side as f32 * 0.25)).sin();
                let seconds = CHORUS_SECONDS + CHORUS_DEPTH_SECONDS * wave;
                delay.retarget(seconds * self.sample_rate, rate);
            }
        }

        self.gate.amount.retarget(effects.gate, rate);
        self.gate.is_open = place.turn(f64::from(effects.gate_steps)) < 0.5;
    }

    pub fn process(&mut self, mut frame: [f32; 2]) -> [f32; 2] {
        if !self.drive.is_zero() {
            let amount = self.drive.next();
            let gain = 1.0 + DRIVE_GAIN * amount * amount;
            // 小さい音ほど持ち上がるので、その分を引いて全体の大きさをそろえる。
            let level = gain.powf(-0.38);
            frame = frame.map(|x| {
                let pushed = x * gain;
                x + (pushed / (1.0 + pushed.abs()) * level - x) * (amount * 4.0).min(1.0)
            });
        }
        if !self.crush.amount.is_zero() {
            frame = self.crush.process(frame);
        }
        if !self.phaser.amount.is_zero() {
            frame = self.phaser.process(frame);
        }
        if !self.chorus.amount.is_zero() {
            frame = self.chorus.process(frame);
        }
        if !self.gate.amount.is_zero() {
            frame = self.gate.process(frame);
        }
        frame
    }
}

/// 標本を間引き、音の大きさの段を粗くする。
#[derive(Default)]
struct Crush {
    amount: Ramp,
    longest: f32,
    waited: f32,
    held: [f32; 2],
    smoothed: [f32; 2],
}

impl Crush {
    fn process(&mut self, frame: [f32; 2]) -> [f32; 2] {
        let amount = self.amount.next();
        let shape = amount * amount;
        let interval = 1.0 + (self.longest - 1.0).max(0.0) * shape;
        self.waited += 1.0;
        if self.waited >= interval {
            self.waited = (self.waited - interval).min(1.0);
            let step = CRUSH_STEP * shape + 1.0e-5;
            self.held = frame.map(|x| (x / step).round() * step);
        }
        // 折り返しの耳ざわりな高音だけを、少し丸める。
        let open = (1.6 / interval).min(1.0);
        let wet = (amount * 8.0).min(1.0);
        [0, 1].map(|i| {
            self.smoothed[i] = flush(self.smoothed[i] + (self.held[i] - self.smoothed[i]) * open);
            frame[i] + (self.smoothed[i] - frame[i]) * wet
        })
    }
}

#[derive(Default)]
struct Phaser {
    amount: Ramp,
    sweeps: [Ramp; 2],
    stages: [[f32; 4]; 2],
    last: [f32; 2],
}

impl Phaser {
    fn process(&mut self, frame: [f32; 2]) -> [f32; 2] {
        let amount = self.amount.next();
        [0, 1].map(|side| {
            let a = self.sweeps[side].next();
            let mut x = frame[side] + self.last[side] * PHASER_FEEDBACK * amount;
            for state in &mut self.stages[side] {
                let y = a * x + *state;
                *state = flush(x - a * y);
                x = y;
            }
            self.last[side] = x;
            frame[side] + (x - frame[side]) * 0.5 * amount
        })
    }
}

/// 少し遅らせた音の遅れを揺らして重ね、厚みと広がりを付ける。
struct Chorus {
    amount: Ramp,
    delays: [Ramp; 2],
    buffer: Vec<[f32; 2]>,
    position: usize,
    is_clear: bool,
}

impl Chorus {
    fn new(sample_rate: f32) -> Self {
        let longest = (CHORUS_SECONDS + CHORUS_DEPTH_SECONDS) * sample_rate;
        let middle = Ramp {
            value: CHORUS_SECONDS * sample_rate,
            step: 0.0,
        };
        Self {
            amount: Ramp::default(),
            delays: [middle; 2],
            buffer: silent_buffer(longest as usize + 4),
            position: 0,
            is_clear: true,
        }
    }

    /// 次に使う時、前の音が残っていないようにする。
    fn clear(&mut self) {
        if !self.is_clear {
            self.buffer.fill([0.0; 2]);
            self.is_clear = true;
        }
    }

    fn process(&mut self, frame: [f32; 2]) -> [f32; 2] {
        self.is_clear = false;
        let length = self.buffer.len();
        self.buffer[self.position] = frame;
        let amount = self.amount.next();
        let out = [0, 1].map(|side| {
            let delay = self.delays[side].next();
            let whole = delay as usize;
            let part = delay - whole as f32;
            let at = |back: usize| self.buffer[(self.position + length - back) % length][side];
            let late = at(whole) * (1.0 - part) + at(whole + 1) * part;
            (frame[side] + late * amount * 0.9) / (1.0 + 0.35 * amount)
        });
        self.position = (self.position + 1) % length;
        out
    }
}

/// 拍に合わせて音を開け閉めする。
struct Gate {
    amount: Ramp,
    is_open: bool,
    level: f32,
    rate: f32,
}

impl Gate {
    fn new(sample_rate: f32) -> Self {
        Self {
            amount: Ramp::default(),
            is_open: true,
            level: 1.0,
            rate: 1.0 - decay_factor(GATE_SECONDS, sample_rate),
        }
    }

    fn process(&mut self, frame: [f32; 2]) -> [f32; 2] {
        let target = if self.is_open { 1.0 } else { 0.0 };
        self.level = flush(self.level + (target - self.level) * self.rate);
        let gain = 1.0 - self.amount.next() * (1.0 - self.level);
        frame.map(|x| x * gain)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f32 = 48_000.0;

    #[test]
    fn effects_at_zero_leave_the_sound_untouched() {
        let mut master = Master::new(RATE);
        for i in 0..1000 {
            if i % CONTROL_FRAMES == 0 {
                let place = Place {
                    position: i as f64 * 0.01,
                    lap: 64.0,
                };
                master.control(&Effects::default(), place);
            }
            let frame = [(i as f32 * 0.1).sin(), 0.3];
            assert_eq!(master.process(frame), frame);
        }
    }

    #[test]
    fn swings_meet_at_the_ends_of_a_lap() {
        for lap in [64.0, 96.0, 112.0] {
            for steps in 1..=32 {
                let turn = |position| Place { position, lap }.turn(f64::from(steps));
                assert_eq!(turn(0.0), turn(lap));
                assert!(
                    (turn(5.3) - turn(lap + 5.3)).abs() < 1.0e-4,
                    "{lap} {steps}"
                );
            }
        }
    }

    #[test]
    fn gate_closes_for_the_latter_half() {
        let mut master = Master::new(RATE);
        let effects = Effects {
            gate: 1.0,
            ..Effects::default()
        };
        let mut heard = [0.0; 2];
        for i in 0..96_000 {
            let position = i as f64 / 6_000.0;
            if i % CONTROL_FRAMES == 0 {
                let place = Place {
                    position,
                    lap: 64.0,
                };
                master.control(&effects, place);
            }
            let [level, _] = master.process([1.0; 2]);
            match position % 2.0 {
                0.9..1.0 => heard[0] = level,
                1.9..2.0 => heard[1] = level,
                _ => {}
            }
        }
        assert!(heard[0] > 0.99 && heard[1] < 0.01, "{heard:?}");
    }
}

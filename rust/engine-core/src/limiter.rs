use crate::dsp::decay_factor;

const THRESHOLD: f32 = 0.7;
const CEILING: f32 = 0.98;
const ATTACK_SECONDS: f32 = 0.002;
const RELEASE_SECONDS: f32 = 0.2;

/// 大きすぎる音を滑らかに抑え、残った山は角を丸めて天井に収める。
pub struct Limiter {
    level: f32,
    attack: f32,
    release: f32,
}

impl Limiter {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            level: 0.0,
            attack: 1.0 - decay_factor(ATTACK_SECONDS, sample_rate),
            release: 1.0 - decay_factor(RELEASE_SECONDS, sample_rate),
        }
    }

    pub fn process(&mut self, frame: [f32; 2]) -> [f32; 2] {
        let peak = frame[0].abs().max(frame[1].abs());
        let rate = if peak > self.level {
            self.attack
        } else {
            self.release
        };
        self.level += (peak - self.level) * rate;
        let gain = THRESHOLD / self.level.max(THRESHOLD);
        frame.map(|sample| round_off(sample * gain))
    }
}

fn round_off(sample: f32) -> f32 {
    let over = sample.abs() - THRESHOLD;
    if over <= 0.0 {
        return sample;
    }
    let room = CEILING - THRESHOLD;
    (THRESHOLD + room * (over / room).tanh()).copysign(sample)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quiet_sound_is_untouched_and_loud_sound_is_contained() {
        let mut limiter = Limiter::new(48_000.0);
        assert_eq!(limiter.process([0.3, -0.5]), [0.3, -0.5]);
        for i in 0..48_000 {
            let loud = 5.0 * (i as f32 * 0.05).sin();
            let out = limiter.process([loud, -loud]);
            assert!(out[0].abs() <= CEILING && out[0] == -out[1]);
        }
    }
}

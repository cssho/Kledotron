const STEPS_PER_BEAT: f64 = 4.0;

/// サンプル数を数えて 16 分音符のステップを出す、全体で共通のクロック。
pub struct Clock {
    frames_per_step: f64,
    frames_until_step: f64,
    next_step: u64,
}

impl Clock {
    pub fn new(sample_rate: f32, bpm: f32) -> Self {
        Self {
            frames_per_step: f64::from(sample_rate) * 60.0 / (f64::from(bpm) * STEPS_PER_BEAT),
            frames_until_step: 0.0,
            next_step: 0,
        }
    }

    /// 1 フレーム進める。ステップの先頭のフレームでだけ、その番号を返す。
    pub fn tick(&mut self) -> Option<u64> {
        let step = (self.frames_until_step <= 0.0).then(|| {
            // 端数を持ち越すので、割り切れないテンポでも長時間でずれない。
            self.frames_until_step += self.frames_per_step;
            let step = self.next_step;
            self.next_step += 1;
            step
        });
        self.frames_until_step -= 1.0;
        step
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn steps_do_not_drift_over_ten_minutes() {
        for sample_rate in [44_100.0_f32, 48_000.0] {
            for bpm in [97.0_f32, 100.0, 133.0] {
                let mut clock = Clock::new(sample_rate, bpm);
                let frames_per_step = f64::from(sample_rate) * 60.0 / (f64::from(bpm) * 4.0);
                let mut expected_step = 0;
                for frame in 0..(sample_rate as u64 * 600) {
                    if let Some(step) = clock.tick() {
                        assert_eq!(step, expected_step);
                        let ideal = step as f64 * frames_per_step;
                        assert!((frame as f64 - ideal).abs() < 1.01, "{frame} != {ideal}");
                        expected_step += 1;
                    }
                }
                let expected_count = (f64::from(bpm) * 4.0 * 10.0) as u64;
                assert!(expected_step.abs_diff(expected_count) <= 1);
            }
        }
    }
}

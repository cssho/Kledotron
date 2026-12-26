const STEPS_PER_BEAT: f64 = 4.0;

/// サンプル数を数えて 16 分音符のステップを出す、全体で共通のクロック。
pub struct Clock {
    sample_rate: f64,
    frames_per_step: f64,
    frames_until_step: f64,
    next_step: u64,
}

impl Clock {
    pub fn new(sample_rate: f32, bpm: f32) -> Self {
        let sample_rate = f64::from(sample_rate);
        Self {
            sample_rate,
            frames_per_step: frames_per_step(sample_rate, bpm),
            frames_until_step: 0.0,
            next_step: 0,
        }
    }

    /// 次のステップまでの残りの割合を保ったままテンポを変えるので、拍の位置は飛ばない。
    pub fn set_bpm(&mut self, bpm: f32) {
        let new = frames_per_step(self.sample_rate, bpm);
        self.frames_until_step *= new / self.frames_per_step;
        self.frames_per_step = new;
    }

    /// 次に鳴るステップの番号。
    pub fn next_step(&self) -> u64 {
        self.next_step
    }

    pub fn frames_per_step(&self) -> f64 {
        self.frames_per_step
    }

    /// 鳴り始めから数えた、今の位置。整数の部分がステップ、小数の部分がその途中の割合。
    pub fn position(&self) -> f64 {
        self.next_step as f64 - self.frames_until_step.max(0.0) / self.frames_per_step
    }

    pub fn steps_per_second(&self) -> f64 {
        self.sample_rate / self.frames_per_step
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

fn frames_per_step(sample_rate: f64, bpm: f32) -> f64 {
    sample_rate * 60.0 / (f64::from(bpm) * STEPS_PER_BEAT)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tempo_change_keeps_the_position_within_the_step() {
        let mut clock = Clock::new(48_000.0, 100.0); // 1 ステップ 7200 フレーム
        for _ in 0..3600 {
            clock.tick();
        }
        clock.set_bpm(50.0); // 1 ステップ 14400 フレーム。残り半分は 7200
        let next = (0..20_000).find(|_| clock.tick().is_some());
        assert_eq!(next, Some(7200));
    }

    #[test]
    fn steps_stay_in_order_while_the_tempo_keeps_moving() {
        let mut clock = Clock::new(48_000.0, 100.0);
        let (mut expected, mut last) = (0, 0_u32);
        for frame in 0..48_000 * 60 {
            clock.set_bpm(110.0 + 50.0 * (frame as f32 / 9000.0).sin());
            if let Some(step) = clock.tick() {
                assert_eq!(step, expected);
                // 160 BPM と 60 BPM の間隔の内側に収まる。
                assert!(step == 0 || (4490..=12_010).contains(&(frame - last)));
                (expected, last) = (expected + 1, frame);
            }
        }
    }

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

//! くり返し再生する録音で、終わりと頭の音をそろえる。
//!
//! 両端では、センサーなどの効きを 0 にして、パッチのとおりの音に戻す。
//! 絵も同じ式で動かすので、変える時は `LoopFade.kt` も直す。

/// 頭の前で、効きを消していく長さ。最後の 1 小節と同じ音を鳴らす長さも兼ねる。
pub(crate) const LEAD_STEPS: f64 = 16.0;
const LONGEST_FADE_IN: f64 = 16.0;
const LONGEST_FADE_OUT: f64 = 32.0;
/// 残響やなめらかな変化が落ち着くように、これだけ早く消し終える。
const SETTLE_STEPS: f64 = 4.0;

/// 録音の頭から数えた `step` での、センサーなどの効き(0〜1)。`length` は録音の長さ。
pub(crate) fn share_at(step: f64, length: f64) -> f32 {
    let quarter = length / 4.0;
    let fade_in = quarter.min(LONGEST_FADE_IN);
    let share = if step < 0.0 {
        1.0 - smooth((step + LEAD_STEPS) / (LEAD_STEPS - SETTLE_STEPS))
    } else if step < length {
        let fade_out = quarter.min(LONGEST_FADE_OUT);
        let settled = length - SETTLE_STEPS.min(length / 8.0);
        smooth(step / fade_in).min(1.0 - smooth((step - settled + fade_out) / fade_out))
    } else {
        smooth((step - length) / fade_in)
    };
    share as f32
}

fn smooth(x: f64) -> f64 {
    let x = x.clamp(0.0, 1.0);
    x * x * (3.0 - 2.0 * x)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn both_ends_are_silent_and_the_middle_is_full() {
        for length in [16.0, 32.0, 128.0, 640.0] {
            for step in [-4.0, -1.0, 0.0, length - length / 8.0, length - 0.01] {
                let step = if step > 0.0 {
                    f64::max(step, length - 4.0)
                } else {
                    step
                };
                assert!(share_at(step, length) < 1e-6, "{step} of {length}");
            }
            for step in [-16.0, length / 2.0, length * 1.25] {
                assert_eq!(share_at(step, length), 1.0, "{step} of {length}");
            }
        }
    }

    /// `LoopFadeTest.kt` と同じ値。
    #[test]
    fn the_picture_uses_the_same_curve() {
        for (step, share) in [
            (-10.0, 0.5),
            (4.0, 0.15625),
            (8.0, 0.5),
            (108.0, 0.5),
            (136.0, 0.5),
        ] {
            assert!((share_at(step, 128.0) - share).abs() < 1e-6, "{step}");
        }
    }
}

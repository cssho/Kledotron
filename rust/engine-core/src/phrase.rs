/// 16 分音符ごとの度数の並び。`None` は休符。
pub struct Phrase(&'static [Option<i32>]);

const fn n(degree: i32) -> Option<i32> {
    Some(degree)
}
const R: Option<i32> = None;

impl Phrase {
    /// 初期フレーズ(2 小節)。
    #[rustfmt::skip]
    pub const DEFAULT: Self = Self(&[
        n(0), R, n(2), R, n(3), R, n(5), R, n(4), R, n(3), R, n(2), R, R, R,
        n(5), R, n(4), R, n(3), R, n(2), n(3), R, R, n(1), R, n(0), R, n(-1), R,
    ]);

    /// 末尾まで来たら先頭に戻る。
    pub fn degree_at(&self, step: u64) -> Option<i32> {
        self.0[(step % self.0.len() as u64) as usize]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_phrase_loops_every_two_bars() {
        for step in 0..32 {
            assert_eq!(
                Phrase::DEFAULT.degree_at(step),
                Phrase::DEFAULT.degree_at(step + 32 * 1000)
            );
        }
        assert_eq!(Phrase::DEFAULT.0.len(), 32);
        assert_eq!(Phrase::DEFAULT.degree_at(0), Some(0));
    }
}
